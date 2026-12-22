package net.caffeinemc.lithium.common.ai.brain;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.behavior.BehaviorControl;
import net.minecraft.world.entity.ai.behavior.ShufflingList;

/**
 * Stream-free policy execution contract for {@code GateBehavior$RunningPolicy}.
 * Ported from CaffeineMC Lithium ({@code ai/task/replace_streams}, LGPLv3).
 */
public interface RunningPolicyNoStream {
    <E extends LivingEntity> void lithium$apply(
            ShufflingList<BehaviorControl<? super E>> behaviors,
            ServerLevel serverLevel,
            E livingEntity,
            long gameTime
    );
}
