package net.caffeinemc.lithium.common.world;

import net.minecraft.world.entity.Mob;

import java.util.Set;

/**
 * Server world extension maintaining the set of {@link Mob}s with active pathfinding paths.
 * Ported from CaffeineMC Lithium ({@code entity/inactive_navigations}, LGPLv3) for MC 1.20.1.
 */
public interface ServerWorldExtended {
    void lithium$setNavigationActive(Mob mobEntity);

    void lithium$setNavigationInactive(Mob mobEntity);

    Set<Mob> lithium$getActiveNavigatingMobs();
}
