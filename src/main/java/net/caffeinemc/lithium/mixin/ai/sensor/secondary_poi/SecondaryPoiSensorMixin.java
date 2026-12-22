package net.caffeinemc.lithium.mixin.ai.sensor.secondary_poi;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.sensing.SecondaryPoiSensor;
import net.minecraft.world.entity.npc.Villager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Skips the 9x5x9=405 block scan in {@link SecondaryPoiSensor#doTick} when a villager's profession
 * has no secondary POI blocks, immediately erasing any stale memory instead.
 * Ported from CaffeineMC Lithium ({@code ai/sensor/secondary_poi}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = SecondaryPoiSensor.class, remap = false)
public class SecondaryPoiSensorMixin {

    @Inject(
            method = {"doTick(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/npc/Villager;)V", "m_5578_"},
            at = @At("HEAD"),
            cancellable = true,
            require = 0
    )
    private void lithium$skipUselessSense(ServerLevel serverWorld, Villager villager, CallbackInfo ci) {
        if (villager.getVillagerData().getProfession().secondaryPoi().isEmpty()) {
            villager.getBrain().eraseMemory(MemoryModuleType.SECONDARY_JOB_SITE);
            ci.cancel();
        }
    }
}
