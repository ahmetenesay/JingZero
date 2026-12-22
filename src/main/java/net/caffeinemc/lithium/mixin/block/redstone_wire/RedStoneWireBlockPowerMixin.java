package net.caffeinemc.lithium.mixin.block.redstone_wire;

import net.caffeinemc.lithium.common.util.DirectionConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.RedStoneWireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Optimizes {@link RedStoneWireBlock#calculateTargetStrength(Level, BlockPos)} by replacing
 * {@code Direction.Plane.HORIZONTAL} iterator allocations with {@link DirectionConstants#HORIZONTAL},
 * deduplicating redundant {@code isRedstoneConductor} &amp; {@code above} block lookups, and routing
 * chunk-interior lookups directly through the resident {@link LevelChunk}.
 * Adapted from CaffeineMC Lithium ({@code block/redstone_wire}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = RedStoneWireBlock.class, remap = false)
public abstract class RedStoneWireBlockPowerMixin {

    @Shadow(aliases = {"f_55508_"})
    private boolean shouldSignal;

    @Shadow(aliases = {"m_55648_"})
    protected abstract int getWireSignal(BlockState state);

    /**
     * @author Lithium / JingZero
     * @reason Deduplicate above conductor check, eliminate iterator allocation, and fast-path chunk-interior reads
     */
    @Overwrite(aliases = {"m_55527_"})
    private int calculateTargetStrength(Level level, BlockPos pos) {
        this.shouldSignal = false;
        int bestNeighbor = level.getBestNeighborSignal(pos);
        this.shouldSignal = true;

        if (bestNeighbor >= 15) {
            return bestNeighbor;
        }

        int wireSignal = 0;
        int lx = pos.getX() & 15;
        int lz = pos.getZ() & 15;
        BlockGetter blockReader = (lx > 0 && lx < 15 && lz > 0 && lz < 15)
                ? level.getChunkAt(pos)
                : level;

        BlockPos abovePos = null;
        int aboveConductorState = -1; // -1 = unknown, 0 = false, 1 = true

        for (Direction dir : DirectionConstants.HORIZONTAL) {
            BlockPos sidePos = pos.relative(dir);
            BlockState sideState = blockReader.getBlockState(sidePos);
            wireSignal = Math.max(wireSignal, this.getWireSignal(sideState));

            boolean sideConductor = sideState.isRedstoneConductor(level, sidePos);
            if (sideConductor) {
                if (aboveConductorState == -1) {
                    abovePos = pos.above();
                    aboveConductorState = blockReader.getBlockState(abovePos).isRedstoneConductor(level, abovePos) ? 1 : 0;
                }
                if (aboveConductorState == 0) {
                    wireSignal = Math.max(wireSignal, this.getWireSignal(blockReader.getBlockState(sidePos.above())));
                }
            } else {
                wireSignal = Math.max(wireSignal, this.getWireSignal(blockReader.getBlockState(sidePos.below())));
            }
        }

        return Math.max(bestNeighbor, wireSignal - 1);
    }
}
