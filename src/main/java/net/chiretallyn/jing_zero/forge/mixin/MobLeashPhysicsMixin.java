package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.physics.LeashPhysicsManager;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Frees native BEPUphysics leash chain resources immediately whenever a mob drops or snaps its leash.
 */
@Mixin(value = Mob.class, remap = false)
public abstract class MobLeashPhysicsMixin {

    @Inject(
            method = {"dropLeash", "m_21455_"},
            at = @At("TAIL"),
            require = 0
    )
    private void jingZero$onDropLeashTail(boolean broadcastPacket, boolean dropLead, CallbackInfo ci) {
        Mob self = (Mob) (Object) this;
        LeashPhysicsManager.getInstance().releaseMobLeashes(self.getId());
    }
}
