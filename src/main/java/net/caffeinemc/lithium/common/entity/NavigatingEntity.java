package net.caffeinemc.lithium.common.entity;

import net.minecraft.world.entity.ai.navigation.PathNavigation;

/**
 * Tracks navigation registration state on {@code Mob} instances so {@code ServerLevel}
 * only checks mobs with an active path during block-collision shape changes.
 * Ported from CaffeineMC Lithium ({@code entity/inactive_navigations}, LGPLv3).
 */
public interface NavigatingEntity {
    boolean lithium$isRegisteredToWorld();

    void lithium$setRegisteredToWorld(PathNavigation navigation);

    PathNavigation lithium$getRegisteredNavigation();

    void lithium$updateNavigationRegistration();

    void lithium$refreshNavigationRegistration();
}
