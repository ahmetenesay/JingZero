package net.caffeinemc.lithium.mixin.ai.task.replace_streams;

import net.caffeinemc.lithium.common.ai.WeightedListIterable;
import net.caffeinemc.lithium.common.ai.brain.RunningPolicyNoStream;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.GateBehavior;
import net.minecraft.world.entity.ai.behavior.ShufflingList;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.Set;
import java.util.stream.Stream;

/**
 * Replaces stream pipelines in {@link GateBehavior} with direct {@link WeightedListIterable}
 * iteration and {@link RunningPolicyNoStream} dispatch.
 * Ported from CaffeineMC Lithium ({@code ai/task/replace_streams}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = GateBehavior.class, remap = false)
public abstract class GateBehaviorMixin<E extends LivingEntity> implements BehaviorControl<E> {

    @Shadow(aliases = {"f_22871_"})
    @Final
    private ShufflingList<BehaviorControl<? super E>> behaviors;

    @Shadow(aliases = {"f_22868_"})
    @Final
    private Set<MemoryModuleType<?>> exitErasedMemories;

    @Shadow(aliases = {"f_256778_"})
    private Behavior.Status status;

    /**
     * @author JellySquid, 2No2Name / Lithium
     * @reason Replace stream filter/forEach with direct loop
     */
    @Override
    @Overwrite(aliases = {"m_22558_"})
    public final void tickOrStop(ServerLevel world, E entity, long time) {
        boolean hasOneTaskRunning = false;
        for (BehaviorControl<? super E> task : WeightedListIterable.cast(this.behaviors)) {
            if (task.getStatus() == Behavior.Status.RUNNING) {
                task.tickOrStop(world, entity, time);
                hasOneTaskRunning |= task.getStatus() == Behavior.Status.RUNNING;
            }
        }
        if (!hasOneTaskRunning) {
            this.doStop(world, entity, time);
        }
    }

    /**
     * @author JellySquid / Lithium
     * @reason Replace stream filter/forEach with direct loop
     */
    @Override
    @Overwrite(aliases = {"m_22562_"})
    public final void doStop(ServerLevel world, E entity, long time) {
        this.status = Behavior.Status.STOPPED;
        for (BehaviorControl<? super E> task : WeightedListIterable.cast(this.behaviors)) {
            if (task.getStatus() == Behavior.Status.RUNNING) {
                task.doStop(world, entity, time);
            }
        }
        Brain<?> brain = entity.getBrain();
        for (MemoryModuleType<?> module : this.exitErasedMemories) {
            brain.eraseMemory(module);
        }
    }

    @Redirect(
            method = {"tryStart", "m_22554_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/entity/ai/behavior/GateBehavior$RunningPolicy;apply(Ljava/util/stream/Stream;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/LivingEntity;J)V"
            ),
            require = 0
    )
    private void lithium$applyNoStream(
            GateBehavior.RunningPolicy runningPolicy,
            Stream<BehaviorControl<? super E>> ignoredStream,
            ServerLevel serverLevel,
            E entity,
            long gameTime) {
        if ((Object) runningPolicy instanceof RunningPolicyNoStream noStream) {
            noStream.lithium$apply(this.behaviors, serverLevel, entity, gameTime);
        } else {
            runningPolicy.apply(ignoredStream, serverLevel, entity, gameTime);
        }
    }
}
