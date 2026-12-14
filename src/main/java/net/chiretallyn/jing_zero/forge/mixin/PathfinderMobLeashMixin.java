package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.physics.LeashPhysicsManager;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.TamableAnimal;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Integrates BEPUphysics v2 simulated rope tension impulses into {@link PathfinderMob#tickLeash()},
 * giving mobs smooth, obstacle-aware spring pull instead of abrupt flat-line snaps.
 */
@Mixin(value = PathfinderMob.class, remap = false)
public abstract class PathfinderMobLeashMixin {

    @Unique
    private static final ThreadLocal<double[]> JINGZERO_ACCEL_SCRATCH =
            ThreadLocal.withInitial(() -> new double[3]);

    @Shadow(aliases = {"m_5823_", "followLeashSpeed"})
    protected abstract double followLeashSpeed();

    @Inject(
            method = {"tickLeash", "m_6119_"},
            at = @At("TAIL"),
            require = 0
    )
    private void jingZero$onTickLeashTail(CallbackInfo ci) {
        PathfinderMob self = (PathfinderMob) (Object) this;
        if (self.level().isClientSide()) {
            return;
        }
        Entity holder = self.getLeashHolder();
        if (holder == null || holder.level() != self.level()) {
            return;
        }
        if (self instanceof TamableAnimal tamable && tamable.isInSittingPose()) {
            return;
        }

        double dist = self.distanceTo(holder);
        double snapDist = net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig.getInstance().leashSnapDistance;
        if (dist > snapDist) {
            return;
        }

        double[] accel = JINGZERO_ACCEL_SCRATCH.get();
        LeashPhysicsManager.getInstance().stepServerLeashTension(self, holder, followLeashSpeed(), accel);

        // Apply gentle BEPU rope-aligned elasticity across the smooth pre-tension band (5.5m..9.8m)
        if (accel[0] != 0.0 || accel[1] != 0.0 || accel[2] != 0.0) {
            double blend = (dist <= 6.0) ? 0.35 : 0.25; // complement vanilla >6.0m pull without overshoot
            Vec3 cur = self.getDeltaMovement();
            self.setDeltaMovement(
                    cur.x + accel[0] * blend,
                    cur.y + accel[1] * blend,
                    cur.z + accel[2] * blend
            );
        }
    }
}
