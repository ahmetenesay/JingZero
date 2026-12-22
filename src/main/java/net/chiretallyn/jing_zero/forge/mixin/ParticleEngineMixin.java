package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * <h1>ParticleEngineMixin</h1>
 * Suppresses vanilla 2D billboard block-break &amp; explosion smoke particles when JingZero's
 * 3D BEPUphysics v2 ConvexHull fracture shards and Intel OpenVKL 2.0 3D volumetric dust/smoke/fire
 * are active, preventing flat vanilla squares from cluttering volumetric 3D debris.
 */
@Mixin(value = ParticleEngine.class, remap = false)
public abstract class ParticleEngineMixin {

    @Inject(method = {"destroy", "m_107355_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$suppressVanillaDestroyParticles(BlockPos pos, BlockState state, CallbackInfo ci) {
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        if (cfg.blockFractureEnabled && cfg.suppressVanillaBreakParticles) {
            ci.cancel();
        }
    }

    @Inject(method = {"createParticle", "m_107370_"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jingZero$suppressVanillaExplosionSmokeBillboards(
            ParticleOptions particleData,
            double x, double y, double z,
            double xSpeed, double ySpeed, double zSpeed,
            CallbackInfoReturnable<Particle> cir) {
        if (particleData == null) return;
        JZPhysicsConfig cfg = JZPhysicsConfig.getInstance();
        if (cfg.explosionSmokeVklEnabled && cfg.suppressVanillaBreakParticles) {
            var type = particleData.getType();
            if (type == ParticleTypes.EXPLOSION || type == ParticleTypes.EXPLOSION_EMITTER) {
                cir.setReturnValue(null);
            }
        }
    }
}
