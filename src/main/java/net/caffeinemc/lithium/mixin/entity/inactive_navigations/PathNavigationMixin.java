package net.caffeinemc.lithium.mixin.entity.inactive_navigations;

import net.caffeinemc.lithium.common.entity.NavigatingEntity;
import net.caffeinemc.lithium.common.entity.inactive_navigations.PathNavigationAccess;
import net.caffeinemc.lithium.common.world.ServerWorldExtended;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.pathfinder.Path;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps {@link ServerWorldExtended} synchronized whenever a {@link Mob}'s {@link PathNavigation}
 * starts, updates, or clears its active path.
 * Ported from CaffeineMC Lithium ({@code entity/inactive_navigations}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = PathNavigation.class, remap = false)
public abstract class PathNavigationMixin implements PathNavigationAccess {

    @Shadow(aliases = {"f_26495_"})
    @Final
    protected Level level;

    @Shadow(aliases = {"f_26496_"})
    protected Path path;

    @Shadow(aliases = {"f_26494_"})
    @Final
    protected Mob mob;

    @Override
    public Mob lithium$getMob() {
        return this.mob;
    }

    @Inject(
            method = {"recomputePath", "m_26569_"},
            at = @At("RETURN"),
            require = 0
    )
    private void lithium$updateListeningStateRecompute(CallbackInfo ci) {
        if (((NavigatingEntity) this.mob).lithium$isRegisteredToWorld()
                && this.level instanceof ServerWorldExtended serverWorld) {
            if (this.path == null) {
                serverWorld.lithium$setNavigationInactive(this.mob);
            } else {
                serverWorld.lithium$setNavigationActive(this.mob);
            }
        }
    }

    @Inject(
            method = {"moveTo(Lnet/minecraft/world/level/pathfinder/Path;D)Z", "m_26536_"},
            at = @At("RETURN"),
            require = 0
    )
    private void lithium$updateListeningStateMoveTo(Path path, double speed, CallbackInfoReturnable<Boolean> cir) {
        if (((NavigatingEntity) this.mob).lithium$isRegisteredToWorld()
                && this.level instanceof ServerWorldExtended serverWorld) {
            if (this.path == null) {
                serverWorld.lithium$setNavigationInactive(this.mob);
            } else {
                serverWorld.lithium$setNavigationActive(this.mob);
            }
        }
    }

    @Inject(
            method = {"stop", "m_26573_"},
            at = @At("RETURN"),
            require = 0
    )
    private void lithium$stopListening(CallbackInfo ci) {
        if (((NavigatingEntity) this.mob).lithium$isRegisteredToWorld()
                && this.level instanceof ServerWorldExtended serverWorld) {
            serverWorld.lithium$setNavigationInactive(this.mob);
        }
    }
}
