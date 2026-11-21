package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.spatial.WorldSpatialManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Accelerates {@link LivingEntity#hasLineOfSight(Entity)} mob AI visibility queries via
 * Intel Embree 4 section-local {@code VoxelRayScene} occlusion tracing ({@code rtcOccluded1}).
 */
@Mixin(value = LivingEntity.class, remap = false)
public abstract class LivingEntitySightMixin {

    @Inject(method = {"hasLineOfSight", "m_142582_"}, at = @At("HEAD"), cancellable = true)
    private void onHasLineOfSight(Entity target, CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (target == null || target.level() != self.level()) {
            cir.setReturnValue(false);
            return;
        }
        Vec3 from = new Vec3(self.getX(), self.getEyeY(), self.getZ());
        Vec3 to = new Vec3(target.getX(), target.getEyeY(), target.getZ());
        if (to.distanceToSqr(from) > 128.0D * 128.0D) {
            cir.setReturnValue(false);
            return;
        }
        WorldSpatialManager mgr = WorldSpatialManager.getOrCreate(self.level());
        if (mgr != null) {
            Boolean occluded = mgr.testColliderOcclusion(from, to);
            if (occluded != null) {
                cir.setReturnValue(!occluded);
            }
        }
    }
}
