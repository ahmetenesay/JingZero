package net.caffeinemc.lithium.mixin.collections.entity_by_type;

import net.minecraft.util.ClassInstanceMultiMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Replaces {@link ClassInstanceMultiMap}'s class map with a thread-safe {@link ConcurrentHashMap}
 * so concurrent {@code find(Class)} queries across Intel oneTBB parallel entity tick workers never
 * corrupt open-addressing probe chains or trigger infinite loops / {@code NullPointerException}.
 * Adapted from CaffeineMC Lithium ({@code collections/entity_by_type}, LGPLv3) for JingZero TBB ticks.
 */
@Mixin(value = ClassInstanceMultiMap.class, remap = false)
public class ClassInstanceMultiMapMixin {

    @Mutable
    @Shadow(aliases = {"f_13527_"})
    @Final
    private Map<Class<?>, List<?>> byClass;

    @Inject(method = "<init>(Ljava/lang/Class;)V", at = @At("RETURN"))
    private void lithium$useReferenceClassMap(Class<?> elementType, CallbackInfo ci) {
        ConcurrentHashMap<Class<?>, List<?>> concurrent = new ConcurrentHashMap<>(Math.max(4, this.byClass.size() * 2));
        concurrent.putAll(this.byClass);
        this.byClass = concurrent;
    }
}
