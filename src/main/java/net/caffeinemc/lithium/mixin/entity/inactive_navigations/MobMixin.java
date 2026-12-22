package net.caffeinemc.lithium.mixin.entity.inactive_navigations;

import net.caffeinemc.lithium.common.entity.NavigatingEntity;
import net.caffeinemc.lithium.common.entity.inactive_navigations.PathNavigationAccess;
import net.caffeinemc.lithium.common.world.ServerWorldExtended;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Tracks a {@link Mob}'s registered {@link PathNavigation} for fast active-navigation updates in MC 1.20.1.
 * Ported from CaffeineMC Lithium ({@code entity/inactive_navigations}, LGPLv3).
 */
@Mixin(value = Mob.class, remap = false)
public abstract class MobMixin extends LivingEntity implements NavigatingEntity {
    @Unique
    private PathNavigation lithium$registeredNavigation;

    protected MobMixin(EntityType<? extends LivingEntity> type, Level level) {
        super(type, level);
    }

    @Shadow(aliases = {"m_21573_"})
    public abstract PathNavigation getNavigation();

    @Override
    public boolean lithium$isRegisteredToWorld() {
        return this.lithium$registeredNavigation != null;
    }

    @Override
    public void lithium$setRegisteredToWorld(PathNavigation navigation) {
        this.lithium$registeredNavigation = navigation;
    }

    @Override
    public PathNavigation lithium$getRegisteredNavigation() {
        return this.lithium$registeredNavigation;
    }

    @Inject(
            method = {"startRiding(Lnet/minecraft/world/entity/Entity;Z)Z", "m_7998_"},
            at = @At("RETURN"),
            require = 0
    )
    private void lithium$onNavigationReplacement(Entity entity, boolean force, CallbackInfoReturnable<Boolean> cir) {
        this.lithium$updateNavigationRegistration();
    }

    @Override
    public void lithium$refreshNavigationRegistration() {
        if (this.lithium$isRegisteredToWorld() && this.level() instanceof ServerWorldExtended serverWorld) {
            PathNavigation navigation = this.getNavigation();
            if (navigation.getPath() != null) {
                serverWorld.lithium$setNavigationActive((Mob) (Object) this);
            } else {
                serverWorld.lithium$setNavigationInactive((Mob) (Object) this);
            }
        }
    }

    @Override
    public void lithium$updateNavigationRegistration() {
        if (this.lithium$isRegisteredToWorld() && this.level() instanceof ServerWorldExtended serverWorld) {
            PathNavigation navigation = this.getNavigation();
            PathNavigation prevNavigation = this.lithium$registeredNavigation;
            if (prevNavigation != navigation) {
                serverWorld.lithium$setNavigationInactive((Mob) (Object) this);
                this.lithium$registeredNavigation = navigation;

                if (prevNavigation instanceof PathNavigationAccess navigationAccess
                        && navigationAccess.lithium$getMob() != (Object) this
                        && navigationAccess.lithium$getMob() instanceof NavigatingEntity otherMob) {
                    otherMob.lithium$refreshNavigationRegistration();
                }

                if (navigation.getPath() != null) {
                    serverWorld.lithium$setNavigationActive((Mob) (Object) this);
                }
            }
        }
    }
}
