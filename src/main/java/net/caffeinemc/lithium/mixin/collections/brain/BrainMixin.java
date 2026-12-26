package net.caffeinemc.lithium.mixin.collections.brain;

import com.mojang.datafixers.util.Pair;
import it.unimi.dsi.fastutil.objects.Object2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.Reference2ReferenceLinkedOpenHashMap;
import net.minecraft.world.entity.ai.Brain;
import net.minecraft.world.entity.ai.memory.ExpirableValue;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.entity.ai.memory.MemoryStatus;
import net.minecraft.world.entity.schedule.Activity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Replaces {@link Brain} backing maps with FastUtil reference/object open hash maps
 * to speed up villager/piglin/warden AI memory lookups and reduce entity allocation size.
 * Ported from CaffeineMC Lithium ({@code collections/brain}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = Brain.class, remap = false)
public class BrainMixin {

    @Mutable
    @Shadow(aliases = {"f_21843_"})
    @Final
    private Map<MemoryModuleType<?>, Optional<? extends ExpirableValue<?>>> memories;

    @Mutable
    @Shadow(aliases = {"f_21844_"})
    @Final
    private Map<?, ?> sensors;

    @Mutable
    @Shadow(aliases = {"f_21847_"})
    @Final
    private Map<Activity, Set<Pair<MemoryModuleType<?>, MemoryStatus>>> activityRequirements;

    @Inject(
            method = "<init>(Ljava/util/Collection;Ljava/util/Collection;Lcom/google/common/collect/ImmutableList;Ljava/util/function/Supplier;)V",
            at = @At("RETURN")
    )
    private void lithium$reinitializeBrainCollections(CallbackInfo ci) {
        this.memories = java.util.Collections.synchronizedMap(new Reference2ObjectOpenHashMap<>(this.memories));
        this.sensors = java.util.Collections.synchronizedMap(new Reference2ReferenceLinkedOpenHashMap<>(this.sensors));
        this.activityRequirements = new Object2ObjectOpenHashMap<>(this.activityRequirements);
    }
}
