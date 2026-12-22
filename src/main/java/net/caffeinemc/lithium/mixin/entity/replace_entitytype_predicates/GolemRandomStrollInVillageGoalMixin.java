package net.caffeinemc.lithium.mixin.entity.replace_entitytype_predicates;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.goal.GolemRandomStrollInVillageGoal;
import net.minecraft.world.entity.ai.goal.RandomStrollGoal;
import net.minecraft.world.entity.npc.Villager;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

import java.util.List;
import java.util.function.Predicate;

/**
 * Replaces untyped entity scan in {@link GolemRandomStrollInVillageGoal} with typed {@code getEntitiesOfClass(Villager.class, ...)}.
 * Ported from CaffeineMC Lithium ({@code entity/replace_entitytype_predicates}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = GolemRandomStrollInVillageGoal.class, remap = false)
public abstract class GolemRandomStrollInVillageGoalMixin extends RandomStrollGoal {
    protected GolemRandomStrollInVillageGoalMixin(PathfinderMob mob, double speedModifier) {
        super(mob, speedModifier);
    }

    @Shadow(aliases = {"m_25405_"})
    protected abstract boolean doesVillagerWantGolem(Villager villager);

    @Redirect(
            method = {"getPositionTowardsVillagerWhoWantsGolem", "m_25411_"},
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/server/level/ServerLevel;getEntities(Lnet/minecraft/world/level/entity/EntityTypeTest;Lnet/minecraft/world/phys/AABB;Ljava/util/function/Predicate;)Ljava/util/List;"
            ),
            require = 0
    )
    private List<Villager> lithium$getVillagersFast(ServerLevel serverWorld, EntityTypeTest<Entity, Villager> filter, AABB box, Predicate<? super Villager> predicate) {
        if (filter == EntityType.VILLAGER) {
            return serverWorld.getEntitiesOfClass(Villager.class, this.mob.getBoundingBox().inflate(32.0), this::doesVillagerWantGolem);
        }
        return serverWorld.getEntities(EntityType.VILLAGER, this.mob.getBoundingBox().inflate(32.0), this::doesVillagerWantGolem);
    }
}
