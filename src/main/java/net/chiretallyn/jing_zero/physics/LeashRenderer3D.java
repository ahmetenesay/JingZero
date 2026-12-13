package net.chiretallyn.jing_zero.physics;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler.BakedModelPart16;
import net.chiretallyn.jing_zero.shader.ShaderSystem;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.LightLayer;
import org.joml.Matrix4f;

/**
 * <h1>LeashRenderer3D</h1>
 * Renders BEPUphysics v2 simulated 3D leashes textured with JingZero's 1K 5-channel UASTC->BC7 KTX2
 * PBR assets ({@code assets/jing_zero/textures/entity/lead/lead_*.ktx2}).
 * <p>
 * <ul>
 *   <li><b>Hardware Ray Tracing (Vulkan TLAS):</b> Submits instances of a pre-baked static tubular
 *       {@link BakedModelPart16} segment along parallel-transport Bishop frames for all simulated
 *       BEPU rope links, providing full 5-channel PBR (Diffuse, Normal, AO, Edge, RHGSBM), POM relief,
 *       and real-time shadows/reflections with zero per-frame BLAS rebuilds.</li>
 *   <li><b>Vulkan Rasterization Fallback:</b> Emits textured 3D prism quads sampled directly from the
 *       KTX2 BC7_SRGB 2D slice view when RT is inactive.</li>
 * </ul>
 */
public final class LeashRenderer3D {

    private static final float ROPE_RADIUS = 0.026f;
    private static final ThreadLocal<double[]> NODE_SCRATCH =
            ThreadLocal.withInitial(() -> new double[BepuLeashChain.TOTAL_NODES * 3]);
    private static volatile BakedModelPart16 unitRopePrism;

    private LeashRenderer3D() {
    }

    /**
     * Bakes once (and caches forever) a unit 4-sided tubular prism spanning {@code [-1, 1]^3}
     * with strictly orthogonal XY side normals and clamped {@code [0, 1]} UVs compatible with
     * {@code PackedModelVertex16}.
     */
    private static BakedModelPart16 getOrBakeUnitRopePrism() {
        BakedModelPart16 cached = unitRopePrism;
        if (cached != null) return cached;
        synchronized (LeashRenderer3D.class) {
            if (unitRopePrism != null) return unitRopePrism;

            // 4 side quads around Z axis: each quad has 4 vertices -> 16 vertices, 24 indices
            float[][] ring = {
                    {1.0f, -1.0f},
                    {1.0f, 1.0f},
                    {-1.0f, 1.0f},
                    {-1.0f, -1.0f}
            };
            float[][] sideNormals = {
                    {1.0f, 0.0f, 0.0f},
                    {0.0f, 1.0f, 0.0f},
                    {-1.0f, 0.0f, 0.0f},
                    {0.0f, -1.0f, 0.0f}
            };

            float[] posX = new float[16];
            float[] posY = new float[16];
            float[] posZ = new float[16];
            float[] normX = new float[16];
            float[] normY = new float[16];
            float[] normZ = new float[16];
            float[] uArr = new float[16];
            float[] vArr = new float[16];
            int[] indices = new int[24];

            int v = 0;
            int idx = 0;
            for (int f = 0; f < 4; f++) {
                float xA = ring[f][0], yA = ring[f][1];
                float xB = ring[(f + 1) & 3][0], yB = ring[(f + 1) & 3][1];
                float nx = sideNormals[f][0], ny = sideNormals[f][1], nz = sideNormals[f][2];

                int base = v;
                // (z=-1, edgeA), (z=+1, edgeA), (z=+1, edgeB), (z=-1, edgeB)
                posX[v] = xA;
                posY[v] = yA;
                posZ[v] = -1.0f;
                uArr[v] = 0.0f;
                vArr[v] = 0.0f;
                normX[v] = nx;
                normY[v] = ny;
                normZ[v] = nz;
                v++;
                posX[v] = xA;
                posY[v] = yA;
                posZ[v] = 1.0f;
                uArr[v] = 1.0f;
                vArr[v] = 0.0f;
                normX[v] = nx;
                normY[v] = ny;
                normZ[v] = nz;
                v++;
                posX[v] = xB;
                posY[v] = yB;
                posZ[v] = 1.0f;
                uArr[v] = 1.0f;
                vArr[v] = 1.0f;
                normX[v] = nx;
                normY[v] = ny;
                normZ[v] = nz;
                v++;
                posX[v] = xB;
                posY[v] = yB;
                posZ[v] = -1.0f;
                uArr[v] = 0.0f;
                vArr[v] = 1.0f;
                normX[v] = nx;
                normY[v] = ny;
                normZ[v] = nz;
                v++;

                indices[idx++] = base;
                indices[idx++] = base + 1;
                indices[idx++] = base + 2;
                indices[idx++] = base;
                indices[idx++] = base + 2;
                indices[idx++] = base + 3;
            }

            unitRopePrism = GpuEntityModelCompiler.getInstance().bakeRawGeometryToFp16(
                    posX, posY, posZ, normX, normY, normZ, uArr, vArr, indices, 16, 24);
            return unitRopePrism;
        }
    }

    /**
     * Simulates &amp; renders the BEPUphysics leash using JingZero's {@code entity/lead} 5-channel KTX2 PBR textures.
     */
    public static <E extends Entity> void renderBepuLeash(
            Mob mob,
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            E holder) {
        if (mob == null || holder == null) return;

        double[] nodes = NODE_SCRATCH.get();
        LeashPhysicsManager.getInstance().updateAndSampleClientLeash(mob, holder, partialTick, nodes);

        VulkanPbrMaterialManager pbrMgr = VulkanPbrMaterialManager.getInstance();
        VulkanPbrMaterialManager.PbrMaterialBinding leadBinding = pbrMgr.lookupEntityPbrMaterial("lead");
        if (leadBinding == null || !leadBinding.has5ChannelArray()) {
            leadBinding = pbrMgr.lookupEntityPbrMaterial("textures/entity/lead.png");
        }

        BlockPos mobBlock = BlockPos.containing(mob.getEyePosition(partialTick));
        BlockPos holderBlock = BlockPos.containing(holder.getEyePosition(partialTick));
        int mobBlockLight = mob.level().getBrightness(LightLayer.BLOCK, mobBlock);
        int holderBlockLight = mob.level().getBrightness(LightLayer.BLOCK, holderBlock);
        int mobSkyLight = mob.level().getBrightness(LightLayer.SKY, mobBlock);
        int holderSkyLight = mob.level().getBrightness(LightLayer.SKY, holderBlock);

        // 1. Hardware Ray Tracing path: submit per-segment static prism instances in world space
        if (ShaderSystem.getInstance().isRtReady()
                && GpuEntityModelCompiler.getInstance().isWorldOrViewmodelActive()
                && leadBinding != null && leadBinding.has5ChannelArray()) {
            BakedModelPart16 prism = getOrBakeUnitRopePrism();
            if (prism != null && prism.getStaticBoneBlas() != null && prism.getStaticBoneBlas().isBuilt()) {
                submitSegmentsToTlas(nodes, prism, leadBinding,
                        mobBlockLight, holderBlockLight, mobSkyLight, holderSkyLight);
                if (GpuEntityModelCompiler.getInstance().isGpuDirectExclusiveMode()) {
                    return;
                }
            }
        }

        // 2. Vulkan Rasterization / Hybrid fallback path using KTX2 2D BC7_SRGB slice view
        if (poseStack == null) return;
        renderRasterFallback(mob, partialTick, poseStack, leadBinding, nodes,
                mobBlockLight, holderBlockLight, mobSkyLight, holderSkyLight);
    }

    private static void submitSegmentsToTlas(
            double[] nodes,
            BakedModelPart16 prism,
            VulkanPbrMaterialManager.PbrMaterialBinding leadBinding,
            int mobBlockLight, int holderBlockLight,
            int mobSkyLight, int holderSkyLight) {
        GpuEntityModelCompiler compiler = GpuEntityModelCompiler.getInstance();
        float[] mat4 = new float[16];
        mat4[15] = 1.0f;

        // Initial reference up vector for twist-free parallel transport along chain segments
        float rx = 0.0f, ry = 1.0f, rz = 0.0f;
        boolean initBasis = false;

        for (int s = 0; s < BepuLeashChain.SEGMENT_COUNT; s++) {
            int i0 = s * 3;
            int i1 = (s + 1) * 3;
            double dx = nodes[i1] - nodes[i0];
            double dy = nodes[i1 + 1] - nodes[i0 + 1];
            double dz = nodes[i1 + 2] - nodes[i0 + 2];
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1e-4) continue;

            float tx = (float) (dx / len);
            float ty = (float) (dy / len);
            float tz = (float) (dz / len);

            if (!initBasis) {
                float refX = (Math.abs(ty) < 0.92f) ? 0.0f : 1.0f;
                float refY = (Math.abs(ty) < 0.92f) ? 1.0f : 0.0f;
                float refZ = 0.0f;
                // right = normalize(cross(ref, T))
                rx = refY * tz - refZ * ty;
                ry = refZ * tx - refX * tz;
                rz = refX * ty - refY * tx;
                initBasis = true;
            } else {
                // Parallel transport: project previous right vector orthogonal to new tangent
                float dot = rx * tx + ry * ty + rz * tz;
                rx -= tx * dot;
                ry -= ty * dot;
                rz -= tz * dot;
            }
            float rLen = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (rLen < 1e-4f) {
                rx = 1.0f;
                ry = 0.0f;
                rz = 0.0f;
                rLen = 1.0f;
            }
            rx /= rLen;
            ry /= rLen;
            rz /= rLen;

            // up = cross(T, right)
            float ux = ty * rz - tz * ry;
            float uy = tz * rx - tx * rz;
            float uz = tx * ry - ty * rx;

            // Slight overlap (1.06x) eliminates hair-thin seams at sharp bends
            float halfLen = (float) (len * 0.5 * 1.06);
            float midX = (float) ((nodes[i0] + nodes[i1]) * 0.5);
            float midY = (float) ((nodes[i0 + 1] + nodes[i1 + 1]) * 0.5);
            float midZ = (float) ((nodes[i0 + 2] + nodes[i1 + 2]) * 0.5);

            // Column-major 4x4 affine transform mapping unit prism [-1, 1]^3 into world segment
            mat4[0] = rx * ROPE_RADIUS;
            mat4[1] = ry * ROPE_RADIUS;
            mat4[2] = rz * ROPE_RADIUS;
            mat4[3] = 0.0f;
            mat4[4] = ux * ROPE_RADIUS;
            mat4[5] = uy * ROPE_RADIUS;
            mat4[6] = uz * ROPE_RADIUS;
            mat4[7] = 0.0f;
            mat4[8] = tx * halfLen;
            mat4[9] = ty * halfLen;
            mat4[10] = tz * halfLen;
            mat4[11] = 0.0f;
            mat4[12] = midX;
            mat4[13] = midY;
            mat4[14] = midZ;
            mat4[15] = 1.0f;

            float frac = (s + 0.5f) / BepuLeashChain.SEGMENT_COUNT;
            int bLight = (int) Mth.lerp(frac, (float) mobBlockLight, (float) holderBlockLight);
            int sLight = (int) Mth.lerp(frac, (float) mobSkyLight, (float) holderSkyLight);
            int packedLight = ((sLight & 0xF) << 20) | ((bLight & 0xF) << 4);

            compiler.submitWorldPbrMeshInstance(
                    prism, mat4, leadBinding, packedLight, OverlayTexture.NO_OVERLAY,
                    1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private static void renderRasterFallback(
            Mob mob,
            float partialTick,
            PoseStack poseStack,
            VulkanPbrMaterialManager.PbrMaterialBinding leadBinding,
            double[] nodes,
            int mobBlockLight, int holderBlockLight,
            int mobSkyLight, int holderSkyLight) {
        if (leadBinding == null || !leadBinding.has5ChannelArray()) return;
        int ktx2TexId = VulkanPbrMaterialManager.getInstance()
                .getOrCreate2dDiffuseSliceTextureId(leadBinding.topSlice());
        if (ktx2TexId <= 0) return;

        double baseX = Mth.lerp(partialTick, mob.xo, mob.getX());
        double baseY = Mth.lerp(partialTick, mob.yo, mob.getY());
        double baseZ = Mth.lerp(partialTick, mob.zo, mob.getZ());

        poseStack.pushPose();
        Matrix4f poseMat = poseStack.last().pose();

        int prevTex = RenderSystem.getShaderTexture(0);
        RenderSystem.setShader(GameRenderer::getPositionColorTexLightmapShader);
        RenderSystem.setShaderTexture(0, ktx2TexId);
        RenderSystem.enableDepthTest();

        BufferBuilder bb = Tesselator.getInstance().getBuilder();
        bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);

        float rx = 0.0f, ry = 1.0f, rz = 0.0f;
        boolean init = false;
        for (int s = 0; s < BepuLeashChain.SEGMENT_COUNT; s++) {
            int i0 = s * 3;
            int i1 = (s + 1) * 3;
            float x0 = (float) (nodes[i0] - baseX);
            float y0 = (float) (nodes[i0 + 1] - baseY);
            float z0 = (float) (nodes[i0 + 2] - baseZ);
            float x1 = (float) (nodes[i1] - baseX);
            float y1 = (float) (nodes[i1 + 1] - baseY);
            float z1 = (float) (nodes[i1 + 2] - baseZ);

            float dx = x1 - x0, dy = y1 - y0, dz = z1 - z0;
            float len = Mth.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1e-4f) continue;

            float tx = dx / len, ty = dy / len, tz = dz / len;
            if (!init) {
                float refX = (Math.abs(ty) < 0.92f) ? 0.0f : 1.0f;
                float refY = (Math.abs(ty) < 0.92f) ? 1.0f : 0.0f;
                rx = refY * tz;
                ry = -refX * tz;
                rz = refX * ty - refY * tx;
                init = true;
            } else {
                float dot = rx * tx + ry * ty + rz * tz;
                rx -= tx * dot;
                ry -= ty * dot;
                rz -= tz * dot;
            }
            float rLen = Mth.sqrt(rx * rx + ry * ry + rz * rz);
            if (rLen < 1e-4f) {
                rx = 1.0f;
                ry = 0.0f;
                rz = 0.0f;
                rLen = 1.0f;
            }
            rx /= rLen;
            ry /= rLen;
            rz /= rLen;
            float ux = ty * rz - tz * ry;
            float uy = tz * rx - tx * rz;
            float uz = tx * ry - ty * rx;

            float ox = rx * ROPE_RADIUS, oy = ry * ROPE_RADIUS, oz = rz * ROPE_RADIUS;
            float vx = ux * ROPE_RADIUS, vy = uy * ROPE_RADIUS, vz = uz * ROPE_RADIUS;

            float frac = (s + 0.5f) / BepuLeashChain.SEGMENT_COUNT;
            int bLight = (int) Mth.lerp(frac, (float) mobBlockLight, (float) holderBlockLight);
            int sLight = (int) Mth.lerp(frac, (float) mobSkyLight, (float) holderSkyLight);
            int uv2 = ((sLight & 0xF) << 20) | ((bLight & 0xF) << 4);

            // Quad A: +/- right
            bb.vertex(poseMat, x0 - ox, y0 - oy, z0 - oz).color(255, 255, 255, 255).uv(0.0f, 0.0f).uv2(uv2).endVertex();
            bb.vertex(poseMat, x1 - ox, y1 - oy, z1 - oz).color(255, 255, 255, 255).uv(1.0f, 0.0f).uv2(uv2).endVertex();
            bb.vertex(poseMat, x1 + ox, y1 + oy, z1 + oz).color(255, 255, 255, 255).uv(1.0f, 1.0f).uv2(uv2).endVertex();
            bb.vertex(poseMat, x0 + ox, y0 + oy, z0 + oz).color(255, 255, 255, 255).uv(0.0f, 1.0f).uv2(uv2).endVertex();
            // Quad B: +/- up
            bb.vertex(poseMat, x0 - vx, y0 - vy, z0 - vz).color(255, 255, 255, 255).uv(0.0f, 0.0f).uv2(uv2).endVertex();
            bb.vertex(poseMat, x1 - vx, y1 - vy, z1 - vz).color(255, 255, 255, 255).uv(1.0f, 0.0f).uv2(uv2).endVertex();
            bb.vertex(poseMat, x1 + vx, y1 + vy, z1 + vz).color(255, 255, 255, 255).uv(1.0f, 1.0f).uv2(uv2).endVertex();
            bb.vertex(poseMat, x0 + vx, y0 + vy, z0 + vz).color(255, 255, 255, 255).uv(0.0f, 1.0f).uv2(uv2).endVertex();
        }

        BufferUploader.drawWithShader(bb.end());
        RenderSystem.setShaderTexture(0, prevTex);
        poseStack.popPose();
    }
}
