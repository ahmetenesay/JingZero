package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.chiretallyn.jing_zero.profiler.JzProfilerManager;
import net.chiretallyn.jing_zero.profiler.ProfilerDomain;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Instruments {@link GameRenderer#render(float, long, boolean)} and
 * {@link GameRenderer#renderLevel(float, long, PoseStack)} across Intel VTune, Intel Advisor,
 * NVIDIA NVTX v3, and Perfetto JSON traces.
 */
@Mixin(value = GameRenderer.class, remap = false)
public abstract class GameRendererProfilerMixin {

    @Unique
    private long jz$renderStartNs = 0L;

    @Unique
    private long jz$renderLevelStartNs = 0L;

    @Inject(method = {"render", "m_109093_"}, at = @At("HEAD"), require = 0)
    private void jz$onRenderHead(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        this.jz$renderStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.MC_RENDER, "GameRenderer::render");
    }

    @Inject(method = {"render", "m_109093_"}, at = @At("RETURN"), require = 0)
    private void jz$onRenderReturn(float partialTicks, long nanoTime, boolean renderLevel, CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.MC_RENDER, this.jz$renderStartNs, "GameRenderer::render");
    }

    @Inject(method = {"renderLevel", "m_109089_"}, at = @At("HEAD"), require = 0)
    private void jz$onRenderLevelHead(float partialTicks, long finishTimeNano, PoseStack poseStack, CallbackInfo ci) {
        this.jz$renderLevelStartNs = JzProfilerManager.getInstance().begin(ProfilerDomain.MC_RENDER, "GameRenderer::renderLevel");
    }

    @Inject(method = {"renderLevel", "m_109089_"}, at = @At("RETURN"), require = 0)
    private void jz$onRenderLevelReturn(float partialTicks, long finishTimeNano, PoseStack poseStack, CallbackInfo ci) {
        JzProfilerManager.getInstance().end(ProfilerDomain.MC_RENDER, this.jz$renderLevelStartNs, "GameRenderer::renderLevel");
    }
}
