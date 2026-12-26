package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.server.tick.DeferredServerMutationQueue;
import net.chiretallyn.jing_zero.server.tick.TbbServerTickCoordinator;
import net.chiretallyn.jing_zero.world.spatial.WorldSpatialManager;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.entity.EntityTickList;
import net.minecraft.world.level.gameevent.GameEvent;
import net.minecraft.world.phys.Vec3;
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

    @org.spongepowered.asm.mixin.Unique
    private long jz$levelTickStartNs = 0L;

    @Inject(method = {"tick", "m_8793_"}, at = @At("HEAD"))
    private void onServerLevelTick(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        this.jz$levelTickStartNs = net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance()
                .begin(net.chiretallyn.jing_zero.profiler.ProfilerDomain.MC_SERVER_TICK, "ServerLevel::tick");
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

    @Inject(method = {"addDuringCommandTeleport", "m_8622_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onAddDuringCommandTeleport(ServerPlayer player, CallbackInfo ci) {
        if (player != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.addDuringCommandTeleport(player));
            ci.cancel();
        }
    }

    @Inject(method = {"addDuringPortalTeleport", "m_8817_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onAddDuringPortalTeleport(ServerPlayer player, CallbackInfo ci) {
        if (player != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.addDuringPortalTeleport(player));
            ci.cancel();
        }
    }

    @Inject(method = {"blockUpdated", "m_6289_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onBlockUpdated(BlockPos pos, Block block, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            BlockPos imm = pos.immutable();
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.blockUpdated(imm, block));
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

    @Inject(method = {"blockEvent", "m_7696_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onBlockEvent(BlockPos pos, Block block, int b0, int b1, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            BlockPos imm = pos.immutable();
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.blockEvent(imm, block, b0, b1));
            ci.cancel();
        }
    }

    @Inject(method = {"gameEvent", "m_214171_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onGameEvent(GameEvent event, Vec3 pos, GameEvent.Context context, CallbackInfo ci) {
        if (event != null && pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.gameEvent(event, pos, context));
            ci.cancel();
        }
    }

    @Inject(method = {"sendBlockUpdated", "m_7260_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onSendBlockUpdated(BlockPos pos, BlockState oldState, BlockState newState, int flags, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            BlockPos imm = pos.immutable();
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.sendBlockUpdated(imm, oldState, newState, flags));
            ci.cancel();
        }
    }

    @Inject(method = {"broadcastEntityEvent", "m_7605_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onBroadcastEntityEvent(Entity entity, byte state, CallbackInfo ci) {
        if (entity != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.broadcastEntityEvent(entity, state));
            ci.cancel();
        }
    }

    @Inject(method = {"levelEvent", "m_5898_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onLevelEvent(Player player, int type, BlockPos pos, int data, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            BlockPos imm = pos.immutable();
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.levelEvent(player, type, imm, data));
            ci.cancel();
        }
    }

    @Inject(method = {"globalLevelEvent", "m_6798_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$onGlobalLevelEvent(int type, BlockPos pos, int data, CallbackInfo ci) {
        if (pos != null && DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            BlockPos imm = pos.immutable();
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(() -> self.globalLevelEvent(type, imm, data));
            ci.cancel();
        }
    }

    @Inject(
            method = {
                    "playSeededSound(Lnet/minecraft/world/entity/player/Player;DDDLnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
                    "m_263505_"
            },
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void jingZero$onPlaySeededSoundPos(
            Player player, double x, double y, double z, Holder<SoundEvent> sound,
            SoundSource source, float volume, float pitch, long seed, CallbackInfo ci) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                    () -> self.playSeededSound(player, x, y, z, sound, source, volume, pitch, seed));
            ci.cancel();
        }
    }

    @Inject(
            method = {
                    "playSeededSound(Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/entity/Entity;Lnet/minecraft/core/Holder;Lnet/minecraft/sounds/SoundSource;FFJ)V",
                    "m_213760_"
            },
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void jingZero$onPlaySeededSoundEntity(
            Player player, Entity entity, Holder<SoundEvent> sound,
            SoundSource source, float volume, float pitch, long seed, CallbackInfo ci) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                    () -> self.playSeededSound(player, entity, sound, source, volume, pitch, seed));
            ci.cancel();
        }
    }

    @Inject(
            method = {
                    "sendParticles(Lnet/minecraft/core/particles/ParticleOptions;DDDIDDDD)I",
                    "m_8767_"
            },
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private <T extends ParticleOptions> void jingZero$onSendParticles(
            T type, double x, double y, double z, int count,
            double dx, double dy, double dz, double speed, CallbackInfoReturnable<Integer> cir) {
        if (DeferredServerMutationQueue.isOnParallelTickWorker()) {
            ServerLevel self = (ServerLevel) (Object) this;
            TbbServerTickCoordinator.getInstance().getMutationQueue().defer(
                    () -> self.sendParticles(type, x, y, z, count, dx, dy, dz, speed));
            cir.setReturnValue(0);
        }
    }

    @Inject(method = {"tick", "m_8793_"}, at = @At("RETURN"), require = 0)
    private void onServerLevelTickTail(BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        try {
            TbbServerTickCoordinator.getInstance().commitDeferredMutationsOnServerThread();
            net.chiretallyn.jing_zero.physics.BepuPhysicsEngine.getInstance().tickServer((ServerLevel) (Object) this);
        } finally {
            net.chiretallyn.jing_zero.profiler.JzProfilerManager.getInstance().end(
                    net.chiretallyn.jing_zero.profiler.ProfilerDomain.MC_SERVER_TICK,
                    this.jz$levelTickStartNs,
                    "ServerLevel::tick");
        }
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
