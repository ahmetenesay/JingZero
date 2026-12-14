package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * <h1>EntityNanForbidMixin</h1>
 * Prevents {@code NaN}, {@code ±Infinity}, or runaway teleport/knockback coordinates, velocities, and rotations
 * from poisoning entity spatial hashes, AABBs, Vulkan transforms, or saved {@code .dat} entity NBT.
 */
@Mixin(value = Entity.class, remap = false)
public abstract class EntityNanForbidMixin {

    @Shadow(aliases = {"m_20343_"})
    public abstract void setPosRaw(double x, double y, double z);

    @Shadow(aliases = {"m_20334_"})
    public abstract void setDeltaMovement(double x, double y, double z);

    @Inject(method = {"setPosRaw(DDD)V", "m_20343_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$guardSetPosRaw(double x, double y, double z, CallbackInfo ci) {
        if (Double.isFinite(x) && Double.isFinite(y) && Double.isFinite(z)
                && Math.abs(x) <= NaNForbidEngine.MAX_WORLD_COORD
                && Math.abs(y) <= NaNForbidEngine.MAX_VERTICAL_COORD
                && Math.abs(z) <= NaNForbidEngine.MAX_WORLD_COORD) {
            return;
        }
        double sx = NaNForbidEngine.sanitizeCoord(x, NaNForbidEngine.Domain.ENTITY_POS);
        double sy = NaNForbidEngine.sanitizeVerticalCoord(y, NaNForbidEngine.Domain.ENTITY_POS);
        double sz = NaNForbidEngine.sanitizeCoord(z, NaNForbidEngine.Domain.ENTITY_POS);
        this.setPosRaw(sx, sy, sz);
        ci.cancel();
    }

    @Inject(method = {"setDeltaMovement(DDD)V", "m_20334_"}, at = @At("HEAD"), cancellable = true)
    private void jingZero$guardSetDeltaMovementScalars(double dx, double dy, double dz, CallbackInfo ci) {
        if (Double.isFinite(dx) && Double.isFinite(dy) && Double.isFinite(dz)
                && Math.abs(dx) <= NaNForbidEngine.MAX_ENTITY_SPEED
                && Math.abs(dy) <= NaNForbidEngine.MAX_ENTITY_SPEED
                && Math.abs(dz) <= NaNForbidEngine.MAX_ENTITY_SPEED) {
            return;
        }
        double sx = NaNForbidEngine.sanitizeVelocity(dx, NaNForbidEngine.Domain.ENTITY_MOTION);
        double sy = NaNForbidEngine.sanitizeVelocity(dy, NaNForbidEngine.Domain.ENTITY_MOTION);
        double sz = NaNForbidEngine.sanitizeVelocity(dz, NaNForbidEngine.Domain.ENTITY_MOTION);
        this.setDeltaMovement(sx, sy, sz);
        ci.cancel();
    }

    @ModifyVariable(
            method = {"setDeltaMovement(Lnet/minecraft/world/phys/Vec3;)V", "m_20256_"},
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private Vec3 jingZero$guardSetDeltaMovementVec(Vec3 motion) {
        return NaNForbidEngine.sanitizeMotionVec3(motion, NaNForbidEngine.Domain.ENTITY_MOTION);
    }

    @ModifyVariable(
            method = {"setYRot(F)V", "m_146922_"},
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private float jingZero$guardSetYRot(float yRot) {
        return NaNForbidEngine.sanitizeAngleDeg(yRot, NaNForbidEngine.Domain.ENTITY_ROTATION);
    }

    @ModifyVariable(
            method = {"setXRot(F)V", "m_146926_"},
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private float jingZero$guardSetXRot(float xRot) {
        return NaNForbidEngine.sanitizeAngleDeg(xRot, NaNForbidEngine.Domain.ENTITY_ROTATION);
    }
}
