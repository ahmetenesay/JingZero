package net.caffeinemc.lithium.mixin.entity.inactive_navigations;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.caffeinemc.lithium.common.world.ServerWorldExtended;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Replaces vanilla's full {@code navigatingMobs} iteration in {@link ServerLevel#sendBlockUpdated}
 * with an active-only {@link ReferenceOpenHashSet} of mobs currently following a pathfinding path.
 * Ported from CaffeineMC Lithium ({@code entity/inactive_navigations}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = ServerLevel.class, remap = false)
public abstract class ServerLevelNavMixin implements ServerWorldExtended {

    @Unique
    private final Set<Mob> lithium$activeNavigatingMobs = ConcurrentHashMap.newKeySet();
    @Mutable
    @Shadow(aliases = {"f_143246_"})
    @Final
    private Set<Mob> navigatingMobs;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void lithium$replaceNavigatingMobsSet(CallbackInfo ci) {
        Set<Mob> concurrent = ConcurrentHashMap.newKeySet();
        if (this.navigatingMobs != null) {
            concurrent.addAll(this.navigatingMobs);
        }
        this.navigatingMobs = concurrent;
    }

    @Override
    public void lithium$setNavigationActive(Mob mobEntity) {
        if (mobEntity != null) {
            this.lithium$activeNavigatingMobs.add(mobEntity);
        }
    }

    @Override
    public void lithium$setNavigationInactive(Mob mobEntity) {
        if (mobEntity != null) {
            this.lithium$activeNavigatingMobs.remove(mobEntity);
        }
    }

    @Override
    public Set<Mob> lithium$getActiveNavigatingMobs() {
        return this.lithium$activeNavigatingMobs;
    }

    @Redirect(
            method = {"sendBlockUpdated(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;I)V", "m_7260_"},
            at = @At(value = "INVOKE", target = "Ljava/util/Set;iterator()Ljava/util/Iterator;"),
            require = 0
    )
    private Iterator<Mob> lithium$iterateOnlyActiveNavigations(Set<Mob> set) {
        return this.lithium$activeNavigatingMobs.iterator();
    }
}
