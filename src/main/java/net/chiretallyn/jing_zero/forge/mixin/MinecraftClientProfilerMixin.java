package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.profiler.JzProfilerManager;
import net.chiretallyn.jing_zero.profiler.ProfilerDomain;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Instruments Minecraft's top-level client loop ({@link Minecraft#runTick(boolean)} and
 * {@link Minecraft#tick()}) across Intel VTune, Intel Advisor, NVIDIA NVTX v3, and Perfetto JSON.
 */
@Mixin(value = Minecraft.class, remap = false)
public abstract class MinecraftClientProfilerMixin {

    @Unique
    private long jz$runTickStartNs = 0L;

    @Unique
    private long jz$clientTickStartNs = 0L;

    @Unique
    private boolean jz$renderThreadNamed = false;

    @Inject(method = {"runTick", "m_91383_"}, at = @At("HEAD"), require = 0)
    private void jz$onRunTickHead(boolean renderLevel, CallbackInfo ci) {
        JzProfilerManager pm = JzProfilerManager.getInstance();
        if (!jz$renderThreadNamed) {
            jz$renderThreadNamed = true;
            pm.nameCurrentThread("Minecraft-Render-Thread");
        }
        this.jz$runTickStartNs = pm.begin(ProfilerDomain.MC_CLIENT, "Minecraft::runTick");
    }

    @Inject(method = {"runTick", "m_91383_"}, at = @At("RETURN"), require = 0)
    private void jz$onRunTickReturn(boolean renderLevel, CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.MC_CLIENT, this.jz$runTickStartNs, "Minecraft::runTick");
    }

    @Inject(method = {"tick", "m_91398_"}, at = @At("HEAD"), require = 0)
    private void jz$onClientTickHead(CallbackInfo ci) {
        this.jz$clientTickStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.MC_CLIENT, "Minecraft::clientTick");
    }

    @Inject(method = {"tick", "m_91398_"}, at = @At("RETURN"), require = 0)
    private void jz$onClientTickReturn(CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.MC_CLIENT, this.jz$clientTickStartNs, "Minecraft::clientTick");
    }
}
