package net.caffeinemc.lithium.mixin.entity.replace_entitytype_predicates;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ai.goal.LlamaFollowCaravanGoal;
import net.minecraft.world.entity.animal.horse.Llama;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import java.util.function.Predicate;

/**
 * Replaces untyped entity scan in {@link LlamaFollowCaravanGoal#canUse()} with typed {@code getEntitiesOfClass(Llama.class, ...)}.
 * Ported from CaffeineMC Lithium ({@code entity/replace_entitytype_predicates}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = LlamaFollowCaravanGoal.class, remap = false)
public class LlamaFollowCaravanGoalMixin {
    @Redirect(
            method = {"canUse", "m_8036_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"
            ),
            require = 0
    )
    private List<Llama> lithium$getLlamasForCaravan(Level world, Entity excluded, AABB box, Predicate<? super Entity> predicate) {
        return world.getEntitiesOfClass(Llama.class, box, entity -> entity != excluded);
    }
}
