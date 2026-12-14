package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.safety.NaNForbidEngine;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Mixin patch for {@link LivingEntity} physics, acceleration, and gravity integration.
 * <p>
 * Updates acceleration mechanics to treat gravity as true linear vector addition
 * rather than multiplying gravity with drag coefficients ("yerçekimine çarpan değil, doğrusal toplama").
 * Allows downward acceleration and impulses to propagate without artificial upward clamping.
 */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class LivingEntityPhysicsMixin {

    @ModifyVariable(
            method = {"setHealth(F)V", "m_21153_"},
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private float jingZero$forbidHealthNaN(float health) {
        if (Float.isFinite(health) && health >= 0.0f) {
            return health;
        }
        LivingEntity self = (LivingEntity) (Object) this;
        return NaNForbidEngine.sanitizeHealth(health, self.getMaxHealth(), NaNForbidEngine.Domain.LIVING_HEALTH_ATTR);
    }

    @ModifyVariable(
            method = {"setAbsorptionAmount(F)V", "m_7911_"},
            at = @At("HEAD"),
            argsOnly = true,
            ordinal = 0
    )
    private float jingZero$forbidAbsorptionNaN(float absorption) {
        if (Float.isFinite(absorption) && absorption >= 0.0f) {
            return absorption;
        }
        return NaNForbidEngine.sanitizeFiniteNonNegativeFloat(
                absorption, 1.0e6f, 0.0f, NaNForbidEngine.Domain.LIVING_HEALTH_ATTR);
    }

    @Inject(method = {"travel", "m_7023_"}, at = @At("TAIL"))
    private void onTravelTail(Vec3 travelVector, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!self.isNoGravity() && !self.onGround() && !self.isInWater() && !self.isInLava()) {
            double gravity = 0.08D;
            var gravityAttr = self.getAttribute(ForgeMod.ENTITY_GRAVITY.get());
            if (gravityAttr != null) {
                gravity = NaNForbidEngine.sanitizeDouble(
                        gravityAttr.getValue(), 0.08D, NaNForbidEngine.Domain.LIVING_HEALTH_ATTR);
            }

            // Restore pure linear vector addition for gravity:
            // Vanilla calculates: (v_y - g) * 0.98 = 0.98 * v_y - 0.98 * g
            // Linear vector addition: (0.98 * v_y) - g
            // Delta offset: -g * (1 - 0.98) = -g * 0.02
            Vec3 movement = self.getDeltaMovement();
            double dragCorrection = 1.0D - 0.9800000190734863D;
            double vy = NaNForbidEngine.sanitizeVelocity(
                    movement.y - (gravity * dragCorrection), NaNForbidEngine.Domain.ENTITY_MOTION);
            self.setDeltaMovement(movement.x, vy, movement.z);
        }
    }
}
