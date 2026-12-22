package net.caffeinemc.lithium.mixin.collections.mob_spawning;

import net.minecraft.util.random.WeightedRandomList;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.level.biome.MobSpawnSettings;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.EnumMap;
import java.util.Map;

/**
 * Replaces {@link MobSpawnSettings}'s {@code spawners} map with a compact array-backed {@link EnumMap}
 * keyed by {@link MobCategory} to accelerate {@code getMobs(MobCategory)} during natural spawning.
 * Ported from CaffeineMC Lithium ({@code collections/mob_spawning}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = MobSpawnSettings.class, remap = false)
public class MobSpawnSettingsMixin {

    @Mutable
    @Shadow(aliases = {"f_48329_"})
    @Final
    private Map<MobCategory, WeightedRandomList<MobSpawnSettings.SpawnerData>> spawners;

    @Inject(method = "<init>(FLjava/util/Map;Ljava/util/Map;)V", at = @At("RETURN"))
    private void lithium$reinitEnumMap(CallbackInfo ci) {
        EnumMap<MobCategory, WeightedRandomList<MobSpawnSettings.SpawnerData>> enumMap = new EnumMap<>(MobCategory.class);
        if (this.spawners != null) {
            enumMap.putAll(this.spawners);
        }
        this.spawners = enumMap;
    }
}
