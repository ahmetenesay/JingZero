package net.caffeinemc.lithium.mixin.alloc.entity_tracker;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.server.network.ServerPlayerConnection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Set;

/**
 * Replaces {@code Sets.newIdentityHashSet()} in {@code ChunkMap$TrackedEntity} with FastUtil
 * {@link ReferenceOpenHashSet} to save memory and cache iterator state on player visibility tracking.
 * Ported from CaffeineMC Lithium ({@code alloc/entity_tracker}, LGPLv3).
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
        return new ReferenceOpenHashSet<>();
    }
}
