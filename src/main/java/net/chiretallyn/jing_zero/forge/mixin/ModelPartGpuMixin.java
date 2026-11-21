package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Map;

/**
 * <h1>ModelPartGpuMixin</h1>
 * Replaces Minecraft's immediate-mode CPU {@link ModelPart} compilation step with JingZero's
 * <b>Bake-Once Pure 16-Bit ({@code FP16}) {@code PackedModelVertex16} + Static Bone {@code VulkanBLAS} / {@code VulkanTLAS}</b>
 * pipeline via {@link GpuEntityModelCompiler}.
 * <p>
 * <ul>
 *   <li>At {@link ModelPart} construction ({@code <init>}), eagerly bakes all {@link ModelPart.Cube} quads
 *       into an off-heap 16-byte-per-vertex {@code FP16} buffer in {@code [-1, +1]} unit space and builds
 *       a static bone {@code VulkanBLAS}.</li>
 *   <li>At {@code ModelPart.compile(...)}, eliminates 100% of vanilla's per-vertex {@code new Vector3f} /
 *       {@code new Vector4f} heap allocations and writes a 64-byte {@code GeometryInstanceRecord}
 *       directly into {@code InstanceGeometrySSBO} for {@code 04_terrain_pbr.rchit}.</li>
 * </ul>
 */
@Mixin(value = ModelPart.class, remap = false)
public abstract class ModelPartGpuMixin {

    @Shadow
    @Final
    private List<ModelPart.Cube> cubes;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void jingZero$onConstructBakeFp16(List<ModelPart.Cube> cubeList, Map<String, ModelPart> children, CallbackInfo ci) {
        if (cubeList != null && !cubeList.isEmpty()) {
            try {
                GpuEntityModelCompiler.getInstance().getOrBakeModelPart((ModelPart) (Object) this);
            } catch (Throwable ignored) {}
        }
    }

    @Inject(
            method = {"compile", "m_104290_"},
            at = @At("HEAD"),
            cancellable = true
    )
    private void jingZero$onCompileGpuFp16(
            PoseStack.Pose pose,
            VertexConsumer consumer,
            int packedLight,
            int packedOverlay,
            float red,
            float green,
            float blue,
            float alpha,
            CallbackInfo ci) {
        if (this.cubes == null || this.cubes.isEmpty()) {
            ci.cancel();
            return;
        }
        if (GpuEntityModelCompiler.getInstance().compileModelPartGpu(
                (ModelPart) (Object) this,
                pose,
                consumer,
                packedLight,
                packedOverlay,
                red, green, blue, alpha)) {
            ci.cancel();
        }
    }
}
