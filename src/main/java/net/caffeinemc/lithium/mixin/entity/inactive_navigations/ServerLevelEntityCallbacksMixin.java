package net.caffeinemc.lithium.mixin.entity.inactive_navigations;

import net.caffeinemc.lithium.common.entity.NavigatingEntity;
import net.caffeinemc.lithium.common.world.ServerWorldExtended;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.navigation.PathNavigation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Set;

/**
 * Registers/unregisters tracked {@link Mob}s with {@link ServerWorldExtended} when loaded/unloaded.
 * Ported from CaffeineMC Lithium ({@code entity/inactive_navigations}, LGPLv3) for MC 1.20.1.
 */
@Mixin(targets = "net.minecraft.server.level.ServerLevel$EntityCallbacks", remap = false)
public class ServerLevelEntityCallbacksMixin {

    @Shadow
    @Final
    ServerLevel this$0;

    @Redirect(
            method = {"onTrackingStart(Lnet/minecraft/world/entity/Entity;)V", "m_141985_"},
            at = @At(value = "INVOKE", target = "Ljava/util/Set;add(Ljava/lang/Object;)Z"),
            require = 0
    )
    private boolean lithium$startListeningOnEntityLoad(Set<Mob> set, Object mobEntityObj) {
        Mob mobEntity = (Mob) mobEntityObj;
        PathNavigation navigation = mobEntity.getNavigation();
        ((NavigatingEntity) mobEntity).lithium$setRegisteredToWorld(navigation);
        if (navigation.getPath() != null) {
            ((ServerWorldExtended) this.this$0).lithium$setNavigationActive(mobEntity);
        }
        return set.add(mobEntity);
    }

    @Redirect(
            method = {"onTrackingEnd(Lnet/minecraft/world/entity/Entity;)V", "m_141981_"},
            at = @At(value = "INVOKE", target = "Ljava/util/Set;remove(Ljava/lang/Object;)Z"),
            require = 0
    )
    private boolean lithium$stopListeningOnEntityUnload(Set<Mob> set, Object mobEntityObj) {
        Mob mobEntity = (Mob) mobEntityObj;
        NavigatingEntity navigatingEntity = (NavigatingEntity) mobEntity;
        if (navigatingEntity.lithium$isRegisteredToWorld()) {
            PathNavigation registeredNavigation = navigatingEntity.lithium$getRegisteredNavigation();
            if (registeredNavigation != null && registeredNavigation.getPath() != null) {
                ((ServerWorldExtended) this.this$0).lithium$setNavigationInactive(mobEntity);
            }
            navigatingEntity.lithium$setRegisteredToWorld(null);
        }
        return set.remove(mobEntity);
    }
}
