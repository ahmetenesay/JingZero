package org.embeddedt.modernfix.common.mixin.perf.attribute_supplier_dedup;

import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import org.embeddedt.modernfix.entity.AttributeInstanceTemplates;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Map;

@Mixin(value = AttributeSupplier.Builder.class, remap = false)
public class AttributeSupplierBuilderMixin {
    @Shadow(aliases = {"f_22262_"})
    @Final
    private Map<Attribute, AttributeInstance> builder;

    @Inject(method = {"build", "m_22265_"}, at = @At(value = "NEW", target = "(Ljava/util/Map;)Lnet/minecraft/world/entity/ai/attributes/AttributeSupplier;"))
    private void deduplicateInstances(CallbackInfoReturnable<AttributeSupplier> cir) {
        this.builder.replaceAll((a, i) -> AttributeInstanceTemplates.intern(i));
    }
}
