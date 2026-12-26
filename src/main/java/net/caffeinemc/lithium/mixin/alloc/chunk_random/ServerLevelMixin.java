package net.caffeinemc.lithium.mixin.alloc.chunk_random;

import net.caffeinemc.lithium.common.world.ChunkRandomSource;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Eliminates {@link BlockPos} allocations inside {@link ServerLevel#tickChunk} random block/fluid/lightning
 * ticks while promoting mutable positions to {@link BlockPos#immutable()} before escaping to tick handlers.
 * Ported from CaffeineMC Lithium ({@code alloc/chunk_random}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = ServerLevel.class, remap = false)
public abstract class ServerLevelMixin {
    @Unique
    private static final ThreadLocal<BlockPos.MutableBlockPos> LITHIUM_RANDOM_POS_IN_CHUNK =
            ThreadLocal.withInitial(BlockPos.MutableBlockPos::new);

    @Redirect(
            method = {"tickChunk", "m_8714_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerLevel;getBlockRandomPos(IIII)Lnet/minecraft/core/BlockPos;"
            ),
            require = 0
    )
    private BlockPos lithium$redirectTickGetRandomPosInChunk(ServerLevel serverWorld, int x, int y, int z, int mask) {
        BlockPos.MutableBlockPos cached = LITHIUM_RANDOM_POS_IN_CHUNK.get();
        ((ChunkRandomSource) serverWorld).lithium$getRandomPosInChunk(x, y, z, mask, cached);
        return cached;
    }

    @ModifyArg(
            method = {"tickChunk", "m_8714_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/block/state/BlockState;randomTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"
            ),
            require = 0
    )
    private BlockPos lithium$immutableBlockTickPos(BlockPos pos) {
        return pos.immutable();
    }

    @ModifyArg(
            method = {"tickChunk", "m_8714_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/material/FluidState;randomTick(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/util/RandomSource;)V"
            ),
            require = 0
    )
    private BlockPos lithium$immutableFluidTickPos(BlockPos pos) {
        return pos.immutable();
    }
}
