package net.chiretallyn.jing_zero.forge.mixin;

import jdk.incubator.vector.FloatVector;
import jdk.incubator.vector.VectorMask;
import jdk.incubator.vector.VectorOperators;
import jdk.incubator.vector.VectorSpecies;
import net.chiretallyn.jing_zero.math.AdaptiveVectorLaneSelector;
import net.chiretallyn.jing_zero.math.MklMath;
import net.minecraft.client.renderer.culling.Frustum;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adaptive-Width Java Vector API ({@code jdk.incubator.vector}) Mixin for {@link Frustum}.
 * <p>
 * Extracts the 6 Gribb-Hartmann frustum planes once per frame into Structure-of-Arrays (SoA)
 * float arrays and evaluates all 6 planes simultaneously in a single 256-bit {@code FloatVector}
 * pass (6/8 lanes = 75% occupancy) or two 128-bit SSE4.2/NEON passes via
 * {@link AdaptiveVectorLaneSelector#FLOAT_SPECIES_FRUSTUM6} (NEVER 512-bit!).
 */
@Mixin(value = Frustum.class, remap = false)
public abstract class FrustumSimdMixin {

    @Unique
    private static final VectorSpecies<Float> FRUSTUM_SP = AdaptiveVectorLaneSelector.FLOAT_SPECIES_FRUSTUM6;
    @Unique
    private static final boolean USE_8_LANE = FRUSTUM_SP.length() >= 8;
    @Unique
    private final float[] jingZero$px = new float[8];
    @Unique
    private final float[] jingZero$py = new float[8];
    @Unique
    private final float[] jingZero$pz = new float[8];
    @Unique
    private final float[] jingZero$pw = new float[8];
    @Shadow(aliases = {"f_252406_"})
    @Final
    private org.joml.Matrix4f matrix;
    @Shadow(aliases = {"f_112996_"})
    private double camX;
    @Shadow(aliases = {"f_112997_"})
    private double camY;
    @Shadow(aliases = {"f_112998_"})
    private double camZ;
    @Unique
    private boolean jingZero$planesReady = false;

    @Inject(method = {"calculateFrustum", "m_253155_"}, at = @At("TAIL"), require = 0)
    private void jingZero$onCalculateFrustumTail(@Coerce Object mv, @Coerce Object proj, CallbackInfo ci) {
        jingZero$syncFrustumPlanes();
    }

    @Inject(method = "<init>(Lnet/minecraft/client/renderer/culling/Frustum;)V", at = @At("TAIL"), require = 0)
    private void jingZero$onCopyCtor(Frustum other, CallbackInfo ci) {
        jingZero$syncFrustumPlanes();
    }

    @Unique
    private void jingZero$syncFrustumPlanes() {
        if (this.matrix == null) {
            this.jingZero$planesReady = false;
            return;
        }
        // Extract column-major clip matrix M: rows r in [0..3] have elements M[r], M[4+r], M[8+r], M[12+r]
        float[] m = MklMath.extractMatrix4x4ColMajor(this.matrix);
        // 6 Gribb-Hartmann planes: Left (r3+r0), Right (r3-r0), Bottom (r3+r1), Top (r3-r1), Near (r3+r2), Far (r3-r2)
        // Left
        jingZero$px[0] = m[3] + m[0];
        jingZero$py[0] = m[7] + m[4];
        jingZero$pz[0] = m[11] + m[8];
        jingZero$pw[0] = m[15] + m[12];
        // Right
        jingZero$px[1] = m[3] - m[0];
        jingZero$py[1] = m[7] - m[4];
        jingZero$pz[1] = m[11] - m[8];
        jingZero$pw[1] = m[15] - m[12];
        // Bottom
        jingZero$px[2] = m[3] + m[1];
        jingZero$py[2] = m[7] + m[5];
        jingZero$pz[2] = m[11] + m[9];
        jingZero$pw[2] = m[15] + m[13];
        // Top
        jingZero$px[3] = m[3] - m[1];
        jingZero$py[3] = m[7] - m[5];
        jingZero$pz[3] = m[11] - m[9];
        jingZero$pw[3] = m[15] - m[13];
        // Near
        jingZero$px[4] = m[3] + m[2];
        jingZero$py[4] = m[7] + m[6];
        jingZero$pz[4] = m[11] + m[10];
        jingZero$pw[4] = m[15] + m[14];
        // Far
        jingZero$px[5] = m[3] - m[2];
        jingZero$py[5] = m[7] - m[6];
        jingZero$pz[5] = m[11] - m[10];
        jingZero$pw[5] = m[15] - m[14];
        // Pad lanes 6 & 7 by duplicating plane 5 (Far) so 8-lane AVX2 evaluation needs zero mask branches
        jingZero$px[6] = jingZero$px[5];
        jingZero$py[6] = jingZero$py[5];
        jingZero$pz[6] = jingZero$pz[5];
        jingZero$pw[6] = jingZero$pw[5];
        jingZero$px[7] = jingZero$px[5];
        jingZero$py[7] = jingZero$py[5];
        jingZero$pz[7] = jingZero$pz[5];
        jingZero$pw[7] = jingZero$pw[5];
        this.jingZero$planesReady = true;
    }

    /**
     * @author JingZero
     * @reason Adaptive 256/128-bit Vector API simultaneous 6-plane frustum-AABB cull test
     */
    @Overwrite(aliases = {"m_113006_"})
    private boolean cubeInFrustum(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
        if (!net.chiretallyn.jing_zero.ui.video.JZVideoConfig.getInstance().cullingEnabled) {
            return true;
        }
        float x0 = (float) (minX - this.camX);
        float y0 = (float) (minY - this.camY);
        float z0 = (float) (minZ - this.camZ);
        float x1 = (float) (maxX - this.camX);
        float y1 = (float) (maxY - this.camY);
        float z1 = (float) (maxZ - this.camZ);

        // Preserve Vanilla infinite-extent AABB visibility (e.g. beacons, global entities)
        if (!Float.isFinite(x0) || !Float.isFinite(y0) || !Float.isFinite(z0)
                || !Float.isFinite(x1) || !Float.isFinite(y1) || !Float.isFinite(z1)) {
            return true;
        }
        if (!this.jingZero$planesReady) {
            jingZero$syncFrustumPlanes();
            if (!this.jingZero$planesReady) {
                return true;
            }
        }

        if (USE_8_LANE) {
            FloatVector vpx = FloatVector.fromArray(FRUSTUM_SP, jingZero$px, 0);
            FloatVector vpy = FloatVector.fromArray(FRUSTUM_SP, jingZero$py, 0);
            FloatVector vpz = FloatVector.fromArray(FRUSTUM_SP, jingZero$pz, 0);
            FloatVector vpw = FloatVector.fromArray(FRUSTUM_SP, jingZero$pw, 0);

            FloatVector vZero = FloatVector.zero(FRUSTUM_SP);
            FloatVector vx = FloatVector.broadcast(FRUSTUM_SP, x0).blend(x1, vpx.compare(VectorOperators.GE, vZero));
            FloatVector vy = FloatVector.broadcast(FRUSTUM_SP, y0).blend(y1, vpy.compare(VectorOperators.GE, vZero));
            FloatVector vz = FloatVector.broadcast(FRUSTUM_SP, z0).blend(z1, vpz.compare(VectorOperators.GE, vZero));

            FloatVector dist = vpx.fma(vx, vpy.fma(vy, vpz.fma(vz, vpw)));
            return !dist.compare(VectorOperators.LT, vZero).anyTrue();
        }

        // 128-bit SSE4.2 / NEON path: two 4-lane passes (planes 0..3, then planes 4..7)
        VectorSpecies<Float> sp4 = FloatVector.SPECIES_128;
        FloatVector vZero = FloatVector.zero(sp4);
        for (int off = 0; off < 8; off += 4) {
            FloatVector vpx = FloatVector.fromArray(sp4, jingZero$px, off);
            FloatVector vpy = FloatVector.fromArray(sp4, jingZero$py, off);
            FloatVector vpz = FloatVector.fromArray(sp4, jingZero$pz, off);
            FloatVector vpw = FloatVector.fromArray(sp4, jingZero$pw, off);
            FloatVector vx = FloatVector.broadcast(sp4, x0).blend(x1, vpx.compare(VectorOperators.GE, vZero));
            FloatVector vy = FloatVector.broadcast(sp4, y0).blend(y1, vpy.compare(VectorOperators.GE, vZero));
            FloatVector vz = FloatVector.broadcast(sp4, z0).blend(z1, vpz.compare(VectorOperators.GE, vZero));
            FloatVector dist = vpx.fma(vx, vpy.fma(vy, vpz.fma(vz, vpw)));
            if (dist.compare(VectorOperators.LT, vZero).anyTrue()) {
                return false;
            }
        }
        return true;
    }
}
