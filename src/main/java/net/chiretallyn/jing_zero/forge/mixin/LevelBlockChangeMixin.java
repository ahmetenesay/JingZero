package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.audio.acoustic.EmbreeAcousticEngine;
import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.chiretallyn.jing_zero.world.spatial.WorldSpatialManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.profiling.InactiveProfiler;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.TickingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Keeps per-{@link Level} Intel Embree 4 chunk voxel BVHs &amp; acoustic ray-tracing caches
 * strictly coherent across every {@code setBlock} mutation on both client and server dimensions,
 * and releases native scenes on close.
 */
@Mixin(value = Level.class, remap = false)
public abstract class LevelBlockChangeMixin {

    @org.spongepowered.asm.mixin.Unique
    private static final ThreadLocal<BlockState> JZ_PRE_BREAK_STATE = new ThreadLocal<>();

    @Inject(method = {"getProfiler", "m_46473_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onGetProfilerHead(CallbackInfoReturnable<ProfilerFiller> cir) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            cir.setReturnValue(InactiveProfiler.INSTANCE);
        }
    }

    @Inject(method = {"addBlockEntityTicker", "m_151523_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onAddBlockEntityTickerHead(TickingBlockEntity ticker, CallbackInfo ci) {
        if (ticker != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            Level level = (Level) (Object) this;
            if (!level.isClientSide) {
                TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> level.addBlockEntityTicker(ticker));
                ci.cancel();
            }
        }
    }

    @Inject(method = {"setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", "m_6933_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onSetBlockHead(BlockPos pos, BlockState state, int flags, int recursionLeft, CallbackInfoReturnable<Boolean> cir) {
        if (pos == null) {
            return;
        }
        Level level = (Level) (Object) this;
        if (level.isClientSide) {
            if (state != null && !state.blocksMotion()) {
                JZ_PRE_BREAK_STATE.set(level.getBlockState(pos));
            } else {
                JZ_PRE_BREAK_STATE.remove();
            }
            return;
        }
        if (!DeferredServerMutationQueue.isOnParallelTickWorker()) {
            return;
        }
        // Unconditionally defer ALL server-side setBlock calls from parallel TBB tick workers.
        // Even within an owned 2x2 chunk region, Level.setBlock mutates dimension-global
        // unsynchronized structures (CollectingNeighborUpdater ArrayDeque, LevelLightEngine
        // FastUtil hash maps, ChunkHolder ShortOpenHashSet, and PoiManager).
        BlockPos immutablePos = pos.immutable();
        TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                () -> level.setBlock(immutablePos, state, flags, recursionLeft));
        cir.setReturnValue(true);
    }

    @Inject(method = {"updateNeighborsAt", "m_46672_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onUpdateNeighborsAtHead(BlockPos pos, Block block, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            Level level = (Level) (Object) this;
            if (!level.isClientSide) {
                BlockPos imm = pos.immutable();
                TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> level.updateNeighborsAt(imm, block));
                ci.cancel();
            }
        }
    }

    @Inject(method = {"updateNeighborsAtExceptFromFacing", "m_46590_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onUpdateNeighborsAtExceptHead(BlockPos pos, Block block, Direction skipSide, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            Level level = (Level) (Object) this;
            if (!level.isClientSide) {
                BlockPos imm = pos.immutable();
                TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                        () -> level.updateNeighborsAtExceptFromFacing(imm, block, skipSide));
                ci.cancel();
            }
        }
    }

    @Inject(method = {"neighborChanged(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;Lnet/minecraft/core/BlockPos;)V", "m_46586_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onNeighborChangedPosHead(BlockPos pos, Block block, BlockPos fromPos, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            Level level = (Level) (Object) this;
            if (!level.isClientSide) {
                BlockPos imm = pos.immutable();
                BlockPos immFrom = fromPos != null ? fromPos.immutable() : imm;
                TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                        () -> level.neighborChanged(imm, block, immFrom));
                ci.cancel();
            }
        }
    }

    @Inject(method = {"neighborChanged(Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/Block;Lnet/minecraft/core/BlockPos;Z)V", "m_213960_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onNeighborChangedStateHead(BlockState state, BlockPos pos, Block block, BlockPos fromPos, boolean isMoving, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            Level level = (Level) (Object) this;
            if (!level.isClientSide) {
                BlockPos imm = pos.immutable();
                BlockPos immFrom = fromPos != null ? fromPos.immutable() : imm;
                TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                        () -> level.neighborChanged(state, imm, block, immFrom, isMoving));
                ci.cancel();
            }
        }
    }

    @Inject(method = {"neighborShapeChanged", "m_213683_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onNeighborShapeChangedHead(Direction dir, BlockState queried, BlockPos pos, BlockPos offsetPos, int flags, int recursionLevel, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            Level level = (Level) (Object) this;
            if (!level.isClientSide) {
                BlockPos imm = pos.immutable();
                BlockPos immOff = offsetPos != null ? offsetPos.immutable() : imm;
                TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                        () -> level.neighborShapeChanged(dir, queried, imm, immOff, flags, recursionLevel));
                ci.cancel();
            }
        }
    }

    @Inject(method = {"updateNeighbourForOutputSignal", "m_46717_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void onUpdateNeighbourForOutputSignalHead(BlockPos pos, Block block, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            Level level = (Level) (Object) this;
            if (!level.isClientSide) {
                BlockPos imm = pos.immutable();
                TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                        () -> level.updateNeighbourForOutputSignal(imm, block));
                ci.cancel();
            }
        }
    }

    @Inject(method = {"setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", "m_6933_"}, at = @At("RETURN"))
    private void onSetBlockReturn(BlockPos pos, BlockState state, int flags, int recursionLeft, CallbackInfoReturnable<Boolean> cir) {
        BlockState prev = JZ_PRE_BREAK_STATE.get();
        JZ_PRE_BREAK_STATE.remove();
        if (Boolean.TRUE.equals(cir.getReturnValue())) {
            Level level = (Level) (Object) this;
            boolean changed = (prev != state);
            if (level.isClientSide && prev != null && changed && prev.blocksMotion() && (state == null || !state.blocksMotion())) {
                net.chiretallyn.jing_zero.physics.fracture.BlockFractureManager.getInstance()
                        .onBlockBrokenByHand(level, pos, prev);
            }
            jingZero$invalidatePos(pos, true);
        }
    }

    @Inject(method = {"onBlockStateChange", "m_6559_"}, at = @At("TAIL"))
    private void onBlockStateChangeTail(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
        if (oldState != newState) {
            jingZero$invalidatePos(pos, false);
        }
    }

    @Inject(method = {"setBlocksDirty", "m_6550_"}, at = @At("TAIL"))
    private void onSetBlocksDirtyTail(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
        if (oldState != newState) {
            jingZero$invalidatePos(pos, false);
        }
    }

    @org.spongepowered.asm.mixin.Unique
    private void jingZero$invalidatePos(BlockPos pos, boolean isDirectEdit) {
        if (pos == null) return;
        Level level = (Level) (Object) this;
        WorldSpatialManager mgr = WorldSpatialManager.getIfPresent(level);
        if (mgr != null) {
            mgr.invalidateBlock(pos);
        }
        if (level.isClientSide) {
            EmbreeAcousticEngine.getInstance().invalidateBlock(level, pos);
            var tre = net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.getInstance();
            if (isDirectEdit) {
                tre.markColumnBlockDirty(pos);
            } else {
                // Passive state/packet updates coalesce onto standard STATIC_TERRAIN without triggering
                // ACTIVE_TERRAIN double-rebuilds (fixes 33,000+ redundant column remeshes during world load!)
                tre.markColumnDirty(pos.getX() >> 4, pos.getZ() >> 4);
            }
            net.chiretallyn.jing_zero.physics.fracture.BlockFractureManager.getInstance().invalidateWorldStatic(pos);
        }
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void onLevelClose(CallbackInfo ci) {
        Level level = (Level) (Object) this;
        WorldSpatialManager.closeForLevel(level);
        net.chiretallyn.jing_zero.physics.BepuPhysicsEngine.getInstance().onWorldUnload(level);
        if (level.isClientSide) {
            EmbreeAcousticEngine.getInstance().onLevelClose(level);
            net.chiretallyn.jing_zero.terrain.TerrainRenderEngine.getInstance().clearMacroColumns();
        }
    }
}
