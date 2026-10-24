package net.chiretallyn.jing_zero.forge.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Mixin patch for {@link Explosion} impulse vectors.
 * <p>
 * Eliminates artificial upward impulse bias by computing vertical explosion vectors
 * from the entity's true center of mass rather than eye level.
 * Allows realistic downward explosion impulses when explosions occur above entities.
 */
@Mixin(value = Explosion.class, remap = false)
public abstract class ExplosionPhysicsMixin {

    @Redirect(
        method = {"explode", "m_46061_"},
        at = @At(value = "INVOKEVIRTUAL", target = "Lnet/minecraft/world/entity/Entity;getEyeY()D")
    )
    private double redirectGetEyeY(Entity entity) {
        // Return entity center of mass (midpoint of height)
        // This eliminates artificial upward bias and enables realistic downward acceleration
        return entity.getY() + (entity.getBbHeight() * 0.5D);
    }
}
