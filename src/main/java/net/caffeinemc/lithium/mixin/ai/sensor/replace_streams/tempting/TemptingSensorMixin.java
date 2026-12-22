package net.caffeinemc.lithium.mixin.ai.sensor.replace_streams.tempting;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.EntitySelector;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.sensing.TemptingSensor;
import net.minecraft.world.entity.ai.targeting.TargetingConditions;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

/**
 * Replaces Java Stream + sorting + Collectors allocation in {@link TemptingSensor#doTick}
 * with a single zero-allocation loop picking the nearest tempting player.
 * Ported from CaffeineMC Lithium ({@code ai/sensor/replace_streams}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = TemptingSensor.class, remap = false)
public abstract class TemptingSensorMixin {

    @Shadow(aliases = {"f_148321_"})
    @Final
    private static TargetingConditions TEMPT_TARGETING;

    @Shadow(aliases = {"m_148336_"})
    protected abstract boolean playerHoldingTemptation(Player player);

    /**
     * @author 2No2Name / Lithium
     * @reason Replace Stream pipeline with direct min-distance loop
     */
    @Overwrite(aliases = {"m_5578_"})
    protected void doTick(ServerLevel serverLevel, PathfinderMob pathfinderMob) {
        Brain<?> brain = pathfinderMob.getBrain();
        ServerPlayer closestPlayer = null;
        double minDist = Double.MAX_VALUE;

        for (ServerPlayer serverPlayer : serverLevel.players()) {
            if (EntitySelector.NO_SPECTATORS.test(serverPlayer)
                    && TEMPT_TARGETING.test(pathfinderMob, serverPlayer)
                    && this.playerHoldingTemptation(serverPlayer)
                    && !pathfinderMob.hasPassenger(serverPlayer)) {
                double dist = pathfinderMob.distanceToSqr(serverPlayer);
                if (dist < minDist) {
                    minDist = dist;
                    closestPlayer = serverPlayer;
                }
            }
        }
        if (closestPlayer != null) {
            brain.setMemory(MemoryModuleType.TEMPTING_PLAYER, closestPlayer);
        } else {
            brain.eraseMemory(MemoryModuleType.TEMPTING_PLAYER);
        }
    }
}
