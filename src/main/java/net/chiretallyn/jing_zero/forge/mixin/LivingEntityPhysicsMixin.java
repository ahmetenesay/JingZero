package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeMod;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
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

    @Inject(method = {"travel", "m_7023_"}, at = @At("TAIL"))
    private void onTravelTail(Vec3 travelVector, CallbackInfo ci) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (!self.isNoGravity() && !self.onGround() && !self.isInWater() && !self.isInLava()) {
            double gravity = 0.08D;
            var gravityAttr = self.getAttribute(ForgeMod.ENTITY_GRAVITY.get());
            if (gravityAttr != null) {
                gravity = gravityAttr.getValue();
            }

            // Restore pure linear vector addition for gravity:
            // Vanilla calculates: (v_y - g) * 0.98 = 0.98 * v_y - 0.98 * g
            // Linear vector addition: (0.98 * v_y) - g
            // Delta offset: -g * (1 - 0.98) = -g * 0.02
            Vec3 movement = self.getDeltaMovement();
            double dragCorrection = 1.0D - 0.9800000190734863D;
            self.setDeltaMovement(movement.x, movement.y - (gravity * dragCorrection), movement.z);
        }
    }
}
