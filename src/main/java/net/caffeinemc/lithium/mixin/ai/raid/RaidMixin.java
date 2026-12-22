package net.caffeinemc.lithium.mixin.ai.raid;

import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.world.entity.raid.Raid;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Defers raid boss bar health aggregation and client sync packets to once per raid tick.
 * Ported from CaffeineMC Lithium ({@code ai/raid}, LGPLv3) for MC 1.20.1.
 */
@Mixin(value = Raid.class, remap = false)
public abstract class RaidMixin {
    @Shadow(aliases = {"f_37682_"})
    @Final
    private ServerBossEvent raidEvent;

    @Shadow(aliases = {"f_37678_"})
    private float totalHealth;
    @Unique
    private boolean lithium$isBarDirty;

    @Shadow(aliases = {"m_37777_"})
    public abstract float getHealthOfLivingRaiders();

    @Inject(method = {"tick", "m_37733_"}, at = @At("HEAD"), require = 0)
    private void lithium$onTick(CallbackInfo ci) {
        if (this.lithium$isBarDirty) {
            float denom = this.totalHealth > 0.0F ? this.totalHealth : 1.0F;
            this.raidEvent.setProgress(Math.clamp(this.getHealthOfLivingRaiders() / denom, 0.0F, 1.0F));
            this.lithium$isBarDirty = false;
        }
    }

    /**
     * @author JellySquid / Lithium
     * @reason Batch bossbar recalculations until the next raid tick
     */
    @Overwrite(aliases = {"m_37776_"})
    public void updateBossbar() {
        this.lithium$isBarDirty = true;
    }
}
