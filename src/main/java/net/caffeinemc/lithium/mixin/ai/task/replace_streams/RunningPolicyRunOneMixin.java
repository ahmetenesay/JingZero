package net.caffeinemc.lithium.mixin.ai.task.replace_streams;

import net.caffeinemc.lithium.common.ai.WeightedListIterable;
import net.caffeinemc.lithium.common.ai.brain.RunningPolicyNoStream;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.Behavior;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.ShufflingList;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Stream-free {@code GateBehavior$RunningPolicy.RUN_ONE} implementation.
 * Ported from CaffeineMC Lithium ({@code ai/task/replace_streams}, LGPLv3).
 */
@Mixin(targets = "net.minecraft.world.entity.ai.behavior.GateBehavior$RunningPolicy$1", remap = false)
public class RunningPolicyRunOneMixin implements RunningPolicyNoStream {
    @Override
    public <E extends LivingEntity> void lithium$apply(
            ShufflingList<BehaviorControl<? super E>> behaviors,
            ServerLevel serverLevel,
            E livingEntity,
            long gameTime) {
        for (BehaviorControl<? super E> behaviorControl : WeightedListIterable.cast(behaviors)) {
            if (behaviorControl.getStatus() == Behavior.Status.STOPPED
                    && behaviorControl.tryStart(serverLevel, livingEntity, gameTime)) {
                return;
            }
        }
    }
}
