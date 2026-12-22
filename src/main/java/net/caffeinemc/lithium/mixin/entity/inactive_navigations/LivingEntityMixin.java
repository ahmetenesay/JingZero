package net.caffeinemc.lithium.mixin.entity.inactive_navigations;

import net.caffeinemc.lithium.common.entity.NavigatingEntity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Refreshes active pathfinding registration when a riding {@link net.minecraft.world.entity.Mob} dismounts.
 * Ported from CaffeineMC Lithium ({@code entity/inactive_navigations}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class LivingEntityMixin {

    @Inject(method = {"stopRiding", "m_8127_"}, at = @At("RETURN"), require = 0)
    private void lithium$onStopRiding(CallbackInfo ci) {
        if (this instanceof NavigatingEntity navigatingEntity) {
            navigatingEntity.lithium$updateNavigationRegistration();
        }
    }
}
