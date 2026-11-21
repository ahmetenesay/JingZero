package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.spatial.WorldSpatialManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.BooleanSupplier;

/**
 * Synchronizes each {@link ServerLevel}'s Intel Embree 4 {@link WorldSpatialManager}
 * (entity BVH snapshot on tick, voxel BVH invalidation on block state change, native scene release on close).
 */
@Mixin(value = ServerLevel.class, remap = false)
public abstract class ServerLevelWorldMixin {

    @Inject(method = {"tick", "m_8793_"}, at = @At("HEAD"))
    private void onServerLevelTick(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        ServerLevel self = (ServerLevel) (Object) this;
        WorldSpatialManager mgr = WorldSpatialManager.getOrCreate(self);
        if (mgr != null) {
            mgr.syncEntities(self.getAllEntities());
        }
    }

    @Inject(method = {"onBlockStateChange", "m_6559_"}, at = @At("TAIL"))
    private void onBlockStateChange(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
        WorldSpatialManager mgr = WorldSpatialManager.getIfPresent((ServerLevel) (Object) this);
        if (mgr != null) {
            mgr.invalidateBlock(pos);
        }
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void onServerLevelClose(CallbackInfo ci) {
        WorldSpatialManager.closeForLevel((ServerLevel) (Object) this);
    }
}
