package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.world.parallel.TbbWorldEngine;
import net.minecraft.world.level.lighting.LevelLightEngine;
import net.minecraft.world.level.lighting.LightEngine;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import javax.annotation.Nullable;

/**
 * Executes BlockLight and SkyLight propagation layers concurrently via Intel oneTBB
 * {@code TbbParallel.parallelInvoke} whenever both independent light layers have pending updates.
 */
@Mixin(value = LevelLightEngine.class, remap = false)
public abstract class LevelLightEngineMixin {

    @Shadow(aliases = {"f_75802_", "blockEngine"})
    @Final
    @Nullable
    private LightEngine<?, ?> blockEngine;

    @Shadow(aliases = {"f_75803_", "skyEngine"})
    @Final
    @Nullable
    private LightEngine<?, ?> skyEngine;

    @Inject(method = {"runLightUpdates", "m_9323_"}, at = @At("HEAD"), cancellable = true)
    private void onRunLightUpdates(CallbackInfoReturnable<Integer> cir) {
        cir.setReturnValue(TbbWorldEngine.runDualLayerLightUpdates(this.blockEngine, this.skyEngine));
    }
}
