package net.caffeinemc.lithium.mixin.entity.replace_entitytype_predicates;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.vehicle.AbstractMinecart;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import java.util.function.Predicate;

/**
 * Queries {@link AbstractMinecart} directly via class-indexed entity sections instead of scanning all
 * entities with a predicate in {@link ArmorStand#pushEntities()}.
 * Ported from CaffeineMC Lithium ({@code entity/replace_entitytype_predicates}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = ArmorStand.class, remap = false)
public class ArmorStandMixin {
    @Shadow(aliases = {"f_31537_"})
    @Final
    private static Predicate<Entity> RIDABLE_MINECARTS;

    @SuppressWarnings({"unchecked", "rawtypes"})
    @Redirect(
            method = {"pushEntities", "m_6138_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/world/level/Level;getEntities(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"
            ),
            require = 0
    )
    private List<Entity> lithium$getMinecartsDirectly(Level world, Entity excluded, AABB box, Predicate<? super Entity> predicate) {
        if (predicate == RIDABLE_MINECARTS) {
            return (List) world.getEntitiesOfClass(AbstractMinecart.class, box,
                    (AbstractMinecart e) -> e != excluded && e.getMinecartType() == AbstractMinecart.Type.RIDEABLE);
        }
        return world.getEntities(excluded, box, predicate);
    }
}
