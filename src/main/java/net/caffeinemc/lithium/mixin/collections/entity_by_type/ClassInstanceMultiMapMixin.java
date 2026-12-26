package net.caffeinemc.lithium.mixin.collections.entity_by_type;

import net.minecraft.util.ClassInstanceMultiMap;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Replaces {@link ClassInstanceMultiMap}'s class map and backing lists with thread-safe
 * {@link ConcurrentHashMap} + {@link CopyOnWriteArrayList} so concurrent {@code find(Class)},
 * {@code iterator()}, {@code add()}, and {@code remove()} calls across Intel oneTBB parallel
 * entity tick workers never corrupt open-addressing probe chains or trigger infinite loops /
 * {@code ConcurrentModificationException} / {@code NullPointerException}.
 * Adapted from CaffeineMC Lithium ({@code collections/entity_by_type}, LGPLv3) for JingZero TBB ticks.
 */
@Mixin(value = ClassInstanceMultiMap.class, remap = false)
public class ClassInstanceMultiMapMixin<T> {

    @Mutable
    @Shadow(aliases = {"f_13527_"})
    @Final
    private Map<Class<?>, List<T>> byClass;

    @Shadow(aliases = {"f_13528_"})
    @Final
    private Class<T> baseClass;

    @Mutable
    @Shadow(aliases = {"f_13529_"})
    @Final
    private List<T> allInstances;

    @Inject(method = "<init>(Ljava/lang/Class;)V", at = @At("RETURN"))
    private void lithium$useReferenceClassMap(Class<T> elementType, CallbackInfo ci) {
        CopyOnWriteArrayList<T> safeAll = new CopyOnWriteArrayList<>(this.allInstances);
        this.allInstances = safeAll;
        ConcurrentHashMap<Class<?>, List<T>> concurrent = new ConcurrentHashMap<>(Math.max(4, this.byClass.size() * 2));
        for (Map.Entry<Class<?>, List<T>> entry : this.byClass.entrySet()) {
            if (entry.getKey() == this.baseClass) {
                concurrent.put(entry.getKey(), safeAll);
            } else {
                concurrent.put(entry.getKey(), new CopyOnWriteArrayList<>(entry.getValue()));
            }
        }
        concurrent.putIfAbsent(this.baseClass, safeAll);
        this.byClass = concurrent;
    }

    @SuppressWarnings("unchecked")
    @Inject(method = {"find", "m_13533_"}, at = @At("HEAD"), cancellable = true)
    private <S> void lithium$findThreadSafe(Class<S> clazz, CallbackInfoReturnable<Collection<S>> cir) {
        if (!this.baseClass.isAssignableFrom(clazz)) {
            throw new IllegalArgumentException("Don't know how to search for " + clazz);
        }
        List<T> list = this.byClass.computeIfAbsent(clazz, c -> {
            CopyOnWriteArrayList<T> filtered = new CopyOnWriteArrayList<>();
            for (T inst : this.allInstances) {
                if (c.isInstance(inst)) {
                    filtered.add(inst);
                }
            }
            return filtered;
        });
        cir.setReturnValue((Collection<S>) Collections.unmodifiableCollection(list));
    }
}
