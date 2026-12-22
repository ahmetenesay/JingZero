package net.caffeinemc.lithium.mixin.collections.entity_by_type;

import it.unimi.dsi.fastutil.objects.Reference2ReferenceOpenHashMap;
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

/**
 * Replaces {@link ClassInstanceMultiMap}'s class map with FastUtil {@link Reference2ReferenceOpenHashMap}
 * for pointer-equality {@code Class<?>} lookups during entity section filtering.
 * Ported from CaffeineMC Lithium ({@code collections/entity_by_type}, LGPLv3).
 */
@Mixin(value = ClassInstanceMultiMap.class, remap = false)
public class ClassInstanceMultiMapMixin {

    @Mutable
    @Shadow(aliases = {"f_13527_"})
    @Final
    private Map<Class<?>, List<?>> byClass;

    @Inject(method = "<init>(Ljava/lang/Class;)V", at = @At("RETURN"))
    private void lithium$useReferenceClassMap(Class<?> elementType, CallbackInfo ci) {
        this.byClass = new Reference2ReferenceOpenHashMap<>(this.byClass);
    }
}
