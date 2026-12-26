package net.caffeinemc.lithium.mixin.alloc.entity_tracker;

import net.minecraft.server.network.ServerPlayerConnection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Replaces {@code Sets.newIdentityHashSet()} in {@code ChunkMap$TrackedEntity} with a thread-safe
 * {@link ConcurrentHashMap#newKeySet()} so entity tracking broadcasts never race with parallel ticks.
 * Adapted from CaffeineMC Lithium ({@code alloc/entity_tracker}, LGPLv3) for JingZero.
 */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity", remap = false)
public class ChunkMapTrackedEntityMixin {

    @Redirect(
            method = "<init>",
            require = 0,
            at = @At(
                    value = "INVOKE",
                    target = "Lcom/google/common/collect/Sets;newIdentityHashSet()Ljava/util/Set;"
            )
    )
    private Set<ServerPlayerConnection> lithium$useFasterTrackerSet() {
        return ConcurrentHashMap.newKeySet();
    }
}
