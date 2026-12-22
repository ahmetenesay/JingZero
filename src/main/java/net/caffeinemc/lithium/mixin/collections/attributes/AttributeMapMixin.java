package net.caffeinemc.lithium.mixin.collections.attributes;

import it.unimi.dsi.fastutil.objects.ReferenceOpenHashSet;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeMap;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/**
 * Replaces {@link AttributeMap}'s dirty attribute set with FastUtil {@link ReferenceOpenHashSet}
 * to cut per-living-entity memory and avoid boxed hashing overhead on attribute updates.
 * Ported from CaffeineMC Lithium ({@code collections/attributes}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = AttributeMap.class, remap = false)
public class AttributeMapMixin {

    @Mutable
    @Shadow(aliases = {"f_22140_"})
    @Final
    private Set<AttributeInstance> dirtyAttributes;

    @Inject(method = "<init>(Lnet/minecraft/world/entity/ai/attributes/AttributeSupplier;)V", at = @At("RETURN"))
    private void lithium$initDirtySet(AttributeSupplier defaultAttributes, CallbackInfo ci) {
        ReferenceOpenHashSet<AttributeInstance> replacement = new ReferenceOpenHashSet<>(0);
        if (this.dirtyAttributes != null && !this.dirtyAttributes.isEmpty()) {
            replacement.addAll(this.dirtyAttributes);
        }
        this.dirtyAttributes = replacement;
    }
}
