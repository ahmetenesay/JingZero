package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.chiretallyn.jing_zero.world.spatial.WorldSpatialManager;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Synchronizes each {@link ServerLevel}'s Intel Embree 4 {@link WorldSpatialManager}
 * (entity BVH snapshot on tick, voxel BVH invalidation on block state change, native scene release on close).
 */
@Mixin(value = ServerLevel.class, remap = false)
public abstract class ServerLevelWorldMixin {

    @Inject(method = {"tick", "m_8793_"}, at = @At("HEAD"))
    private void onServerLevelTick(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        ServerLevel self = (ServerLevel) (Object) this;
        if (TbbServerTickCoordinator.getInstance().wasLevelSyncedThisTick(self)) {
            return;
        }
        WorldSpatialManager mgr = WorldSpatialManager.getOrCreate(self);
        if (mgr != null) {
            mgr.syncEntities(self.getAllEntities());
        }
    }

    @Redirect(
            method = {"tick", "m_8793_"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/entity/EntityTickList;forEach(Ljava/util/function/Consumer;)V"),
            require = 0
    )
    private void jingZero$parallelEntityTickForEach(EntityTickList entityList, Consumer<Entity> consumer) {
        TbbServerTickCoordinator.getInstance().parallelTickEntities(
                (ServerLevel) (Object) this, entityList, consumer);
    }

    @Inject(method = {"addFreshEntity", "m_7967_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onAddFreshEntity(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (entity != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.addFreshEntity(entity));
            cir.setReturnValue(true);
        }
    }

    @Inject(method = {"addDuringTeleport", "m_143334_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onAddDuringTeleport(Entity entity, CallbackInfo ci) {
        if (entity != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.addDuringTeleport(entity));
            ci.cancel();
        }
    }

    @Inject(method = {"addWithUUID", "m_8847_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onAddWithUUID(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (entity != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.addWithUUID(entity));
            cir.setReturnValue(true);
        }
    }

    @Inject(method = {"tryAddFreshEntityWithPassengers", "m_8860_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onTryAddFreshEntityWithPassengers(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (entity != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.tryAddFreshEntityWithPassengers(entity));
            cir.setReturnValue(true);
        }
    }

    @Inject(method = {"tick", "m_8793_"}, at = @At("TAIL"), require = 0)
    private void onServerLevelTickTail(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        TbbServerTickCoordinator.getInstance().commitDeferredMutationsOnServerThread();
        net.chiretallyn.jing_zero.physics.BepuPhysicsEngine.getInstance().tickServer((ServerLevel) (Object) this);
    }

    @Inject(method = {"onBlockStateChange", "m_6559_"}, at = @At("TAIL"))
    private void onBlockStateChange(BlockPos pos, BlockState oldState, BlockState newState, CallbackInfo ci) {
        WorldSpatialManager mgr = WorldSpatialManager.getIfPresent((ServerLevel) (Object) this);
        if (mgr != null) {
            mgr.invalidateBlock(pos);
        }
    }

    @ModifyConstant(
            method = {"explode", "m_254877_"},
            constant = @Constant(doubleValue = 4096.0D),
            require = 0
    )
    private double jingZero$extendExplosionPacketBroadcastRadiusSq(double originalSq) {
        // Extend vanilla 64-block (4-chunk) ClientboundExplodePacket cap to 10,000 blocks (100,000,000.0)
        // for extreme-range blasts (e.g. CWSM Formidibomb).
        return 100_000_000.0D;
    }

    @Inject(method = "close", at = @At("TAIL"))
    private void onServerLevelClose(CallbackInfo ci) {
        ServerLevel self = (ServerLevel) (Object) this;
        TbbServerTickCoordinator.getInstance().onLevelClosed(self);
        WorldSpatialManager.closeForLevel(self);
    }
}
