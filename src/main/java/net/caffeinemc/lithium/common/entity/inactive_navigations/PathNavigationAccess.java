package net.caffeinemc.lithium.common.entity.inactive_navigations;

import net.minecraft.world.entity.Mob;

/**
 * Helper interface implemented on {@link net.minecraft.world.entity.ai.navigation.PathNavigation}
 * via {@code PathNavigationMixin} to read {@code mob} without reflection or brittle field accessors.
 * Ported from CaffeineMC Lithium ({@code entity/inactive_navigations}, LGPLv3).
 */
public interface PathNavigationAccess {
    Mob lithium$getMob();
}
