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
import net.chiretallyn.jing_zero.math.MklMath;

/**
 * <h1>LeashRenderer3D</h1>
 * Renders BEPUphysics v2 simulated thick 3D cylindrical braided ropes textured with JingZero's
 * 1K 5-channel UASTC->BC7 KTX2 PBR assets ({@code assets/jing_zero/textures/entity/lead/lead_*.ktx2}).
 * <p>
 * <ul>
 *   <li><b>Hardware Ray Tracing (Vulkan TLAS):</b> Submits instances of a pre-baked 48-sided cylindrical
 *       {@link BakedModelPart16} rope segment along parallel-transport Bishop frames for all simulated
 *       BEPU rope links, providing full 5-channel PBR (Diffuse, Normal, AO, Edge, RHGSBM), POM relief,
 *       and real-time shadows/reflections with zero per-frame BLAS rebuilds.</li>
 *   <li><b>Vulkan Rasterization Fallback:</b> Emits thick 48-sided textured 3D cylinder quads sampled directly
 *       from the KTX2 BC7_SRGB 2D slice view when RT is inactive.</li>
 * </ul>
 */
public final class LeashRenderer3D {

    /**
     * Physical half-thickness (radius) of the thick braided 3D rope (~8.4 cm outer diameter).
     */
    public static final float ROPE_RADIUS = 0.042f;
    public static final int CYLINDER_SIDES = 64;
    public static final int MAX_LONGITUDINAL_SEGMENTS = net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig.MAX_LONGITUDINAL_SEGMENTS;
    /**
     * World-space length of one square braided-rope texture tile (~1 circumference = 0.264 m).
     */
    public static final float UV_TILE_METERS = (float) (2.0 * Math.PI * ROPE_RADIUS);
    /**
     * Number of pre-baked static BLAS UV bands spanning {@code [0, 1]} so TLAS instances tile continuously across arc length.
     */
    private static final int UNIT_ROPE_UV_BANDS = 16;
    private static volatile BakedModelPart16[] unitRopeCylinderBands;
    private static final ThreadLocal<double[]> NODE_SCRATCH =
            ThreadLocal.withInitial(() -> new double[BepuLeashChain.TOTAL_NODES * 3]);
    private static final ThreadLocal<double[]> SPLINE_SCRATCH =
            ThreadLocal.withInitial(() -> new double[(MAX_LONGITUDINAL_SEGMENTS + 1) * 3]);
    private static final ThreadLocal<float[]> MAT4_SCRATCH =
            ThreadLocal.withInitial(() -> new float[16]);
    private static final float[] COS_TABLE = new float[CYLINDER_SIDES + 1];
    private static final float[] SIN_TABLE = new float[CYLINDER_SIDES + 1];

    static {
        for (int f = 0; f <= CYLINDER_SIDES; f++) {
            double a = (2.0 * Math.PI * (f % CYLINDER_SIDES)) / CYLINDER_SIDES;
            COS_TABLE[f] = (float) Math.cos(a) * ROPE_RADIUS;
            SIN_TABLE[f] = (float) Math.sin(a) * ROPE_RADIUS;
        }
    }

    private static double catmullRom(double p0, double p1, double p2, double p3, double t) {
        double t2 = t * t;
        double t3 = t2 * t;
        return 0.5 * ((2.0 * p1)
                + (-p0 + p2) * t
                + (2.0 * p0 - 5.0 * p1 + 4.0 * p2 - p3) * t2
                + (-p0 + 3.0 * p1 - 3.0 * p2 + p3) * t3);
    }

    /**
     * Resamples the BEPU physics control nodes into a smooth Catmull-Rom longitudinal curve
     * with dynamic resolution in {@code [16 .. 512]} proportional to actual rope arc length
     * and stretch margin.
     *
     * @return actual longitudinal segment count generated in {@code outPts}
     */
    public static int resampleRopeSpline(double[] ctrlNodes, double[] outPts) {
        int ctrlCount = BepuLeashChain.TOTAL_NODES;
        double arcLen = 0.0;
        for (int i = 0; i < ctrlCount - 1; i++) {
            int a = i * 3;
            int b = (i + 1) * 3;
            double dx = ctrlNodes[b] - ctrlNodes[a];
            double dy = ctrlNodes[b + 1] - ctrlNodes[a + 1];
            double dz = ctrlNodes[b + 2] - ctrlNodes[a + 2];
            arcLen += Math.sqrt(dx * dx + dy * dy + dz * dz);
        }
        float snapDist = net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig.getInstance().leashSnapDistance;
        int segCount = net.chiretallyn.jing_zero.ui.physics.JZPhysicsConfig.computeDynamicLongitudinalSegments(arcLen, snapDist);
        // Chunk-based LOD (1 chunk = 16 blocks): keeps full 64-sided braided cylinder smoothness while preventing
        // thousands of redundant TLAS instances (7 leashes x 512 instances was burning 1,200+ ms/frame!).
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        int visualCap = 48; // 0..1 chunk: 48 miter-joined smooth segments (~12cm each) x 64 radial sides
        if (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null) {
            net.minecraft.world.phys.Vec3 cam = mc.gameRenderer.getMainCamera().getPosition();
            double midX = (ctrlNodes[0] + ctrlNodes[maxIdx(ctrlCount) * 3]) * 0.5;
            double midY = (ctrlNodes[1] + ctrlNodes[maxIdx(ctrlCount) * 3 + 1]) * 0.5;
            double midZ = (ctrlNodes[2] + ctrlNodes[maxIdx(ctrlCount) * 3 + 2]) * 0.5;
            double distBlocks = Math.sqrt(
                    (midX - cam.x) * (midX - cam.x)
                            + (midY - cam.y) * (midY - cam.y)
                            + (midZ - cam.z) * (midZ - cam.z));
            double distChunks = distBlocks / 16.0;
            if (distChunks > 4.0) visualCap = 12;
            else if (distChunks > 2.0) visualCap = 20;
            else if (distChunks > 1.0) visualCap = 32;
        }
        if (segCount > visualCap) segCount = visualCap;
        int maxIdx = ctrlCount - 1;
        for (int s = 0; s <= segCount; s++) {
            double u = (double) s / (double) segCount * maxIdx;
            int i1 = Math.min(maxIdx, Math.max(0, (int) Math.floor(u)));
            double t = u - i1;
            int i0 = Math.max(0, i1 - 1);
            int i2 = Math.min(maxIdx, i1 + 1);
            int i3 = Math.min(maxIdx, i1 + 2);
            int o = s * 3;
            outPts[o] = catmullRom(ctrlNodes[i0 * 3], ctrlNodes[i1 * 3], ctrlNodes[i2 * 3], ctrlNodes[i3 * 3], t);
            outPts[o + 1] = catmullRom(ctrlNodes[i0 * 3 + 1], ctrlNodes[i1 * 3 + 1], ctrlNodes[i2 * 3 + 1], ctrlNodes[i3 * 3 + 1], t);
            outPts[o + 2] = catmullRom(ctrlNodes[i0 * 3 + 2], ctrlNodes[i1 * 3 + 2], ctrlNodes[i2 * 3 + 2], ctrlNodes[i3 * 3 + 2], t);
        }
        return segCount;
    }

    private static int maxIdx(int count) {
        return Math.max(0, count - 1);
    }

    private LeashRenderer3D() {
    }

    /**
     * Bakes once (and caches forever) {@link #UNIT_ROPE_UV_BANDS} unit 64-sided cylindrical rope prisms
     * spanning {@code [-1, 1]^3}, each covering a slice {@code [b/N, (b+1)/N]} of the longitudinal UV axis
     * so high-density TLAS instances tile seamlessly along the rope's true arc length instead of repeating
     * the entire texture on every segment.
     */
    private static BakedModelPart16[] getOrBakeUnitRopeCylinderBands() {
        BakedModelPart16[] cached = unitRopeCylinderBands;
        if (cached != null) return cached;
        synchronized (LeashRenderer3D.class) {
            if (unitRopeCylinderBands != null) return unitRopeCylinderBands;
            BakedModelPart16[] bands = new BakedModelPart16[UNIT_ROPE_UV_BANDS];
            for (int b = 0; b < UNIT_ROPE_UV_BANDS; b++) {
                float u0 = (float) b / (float) UNIT_ROPE_UV_BANDS;
                float u1 = (float) (b + 1) / (float) UNIT_ROPE_UV_BANDS;
                bands[b] = bakeUnitRopeCylinderBand(u0, u1);
            }
            unitRopeCylinderBands = bands;
            return bands;
        }
    }

    private static BakedModelPart16 bakeUnitRopeCylinderBand(float uStart, float uEnd) {
        // Clean straight cylinder (z in [-1, 1], r = 1.0, strictly radial normals nZ = 0).
        // Zero overlap / zero inward bevel prevents black self-shadow stripes between adjacent TLAS instances.
        final int zRings = 1;
        final float[] ringZ = {-1.0f, 1.0f};
        final float[] ringR = {1.0f, 1.0f};
        final float[] ringNz = {0.0f, 0.0f};
        final float[] ringNr = {1.0f, 1.0f};

        int vertexCount = CYLINDER_SIDES * zRings * 4;
        int indexCount = CYLINDER_SIDES * zRings * 6;

        float[] posX = new float[vertexCount];
        float[] posY = new float[vertexCount];
        float[] posZ = new float[vertexCount];
        float[] normX = new float[vertexCount];
        float[] normY = new float[vertexCount];
        float[] normZ = new float[vertexCount];
        float[] uArr = new float[vertexCount];
        float[] vArr = new float[vertexCount];
        int[] indices = new int[indexCount];

        int v = 0;
        int idx = 0;
        for (int rz = 0; rz < zRings; rz++) {
            float z0 = ringZ[rz];
            float z1 = ringZ[rz + 1];
            float rad0 = ringR[rz];
            float rad1 = ringR[rz + 1];
            float nRad0 = ringNr[rz];
            float nRad1 = ringNr[rz + 1];
            float nZ0 = ringNz[rz];
            float nZ1 = ringNz[rz + 1];

            float t0 = (z0 - ringZ[0]) / (ringZ[zRings] - ringZ[0]);
            float t1 = (z1 - ringZ[0]) / (ringZ[zRings] - ringZ[0]);
            float u0 = uStart + (uEnd - uStart) * t0;
            float u1 = uStart + (uEnd - uStart) * t1;

            for (int f = 0; f < CYLINDER_SIDES; f++) {
                double a0 = (2.0 * Math.PI * f) / CYLINDER_SIDES;
                double a1 = (2.0 * Math.PI * ((f + 1) % CYLINDER_SIDES)) / CYLINDER_SIDES;

                // Smooth vertex normals per radial edge (no flat faceting across 64 sides)
                float c0 = (float) Math.cos(a0);
                float s0 = (float) Math.sin(a0);
                float c1 = (float) Math.cos(a1);
                float s1 = (float) Math.sin(a1);

                float v0 = (float) f / CYLINDER_SIDES;
                float v1 = (float) (f + 1) / CYLINDER_SIDES;

                int base = v;
                posX[v] = c0 * rad0;
                posY[v] = s0 * rad0;
                posZ[v] = z0;
                uArr[v] = u0;
                vArr[v] = v0;
                normX[v] = c0 * nRad0;
                normY[v] = s0 * nRad0;
                normZ[v] = nZ0;
                v++;

                posX[v] = c0 * rad1;
                posY[v] = s0 * rad1;
                posZ[v] = z1;
                uArr[v] = u1;
                vArr[v] = v0;
                normX[v] = c0 * nRad1;
                normY[v] = s0 * nRad1;
                normZ[v] = nZ1;
                v++;

                posX[v] = c1 * rad1;
                posY[v] = s1 * rad1;
                posZ[v] = z1;
                uArr[v] = u1;
                vArr[v] = v1;
                normX[v] = c1 * nRad1;
                normY[v] = s1 * nRad1;
                normZ[v] = nZ1;
                v++;

                posX[v] = c1 * rad0;
                posY[v] = s1 * rad0;
                posZ[v] = z0;
                uArr[v] = u0;
                vArr[v] = v1;
                normX[v] = c1 * nRad0;
                normY[v] = s1 * nRad0; normZ[v] = nZ0; v++;

                indices[idx++] = base;
                indices[idx++] = base + 1;
                indices[idx++] = base + 2;
                indices[idx++] = base;
                indices[idx++] = base + 2;
                indices[idx++] = base + 3;
            }
        }

        return GpuEntityModelCompiler.getInstance().bakeRawGeometryToFp16(
                posX, posY, posZ, normX, normY, normZ, uArr, vArr, indices, vertexCount, indexCount);
    }

    /**
     * Simulates &amp; renders the thick BEPUphysics 3D rope using JingZero's {@code entity/lead} 5-channel KTX2 PBR textures.
     */
    public static <E extends Entity> void renderBepuLeash(
            Mob mob,
            float partialTick,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            E holder) {
        if (mob == null || holder == null) return;
        long _jzProfLeashStart = net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                .begin(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_LEASH);
        try {

        double[] ctrlNodes = NODE_SCRATCH.get();
        LeashPhysicsManager.getInstance().updateAndSampleClientLeash(mob, holder, partialTick, ctrlNodes);
        double[] nodes = SPLINE_SCRATCH.get();
        int segCount = resampleRopeSpline(ctrlNodes, nodes);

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

            // 1. Hardware Ray Tracing path: submit arc-length-banded 64-sided cylindrical instances in world space.
            // Never fall through to the heavy CPU rasterizer when RT is active (eliminates 900K+ wasted CPU vertices/frame!).
            if (ShaderSystem.getInstance().isWorldCompositePipelineActive()
                    && !ShaderSystem.getInstance().isComputePtActiveMode()
                && GpuEntityModelCompiler.getInstance().isWorldOrViewmodelActive()
                && leadBinding != null && leadBinding.has5ChannelArray()) {
            BakedModelPart16[] cylBands = getOrBakeUnitRopeCylinderBands();
            if (cylBands != null && cylBands[0] != null
                    && cylBands[0].getStaticBoneBlas() != null && cylBands[0].getStaticBoneBlas().isBuilt()) {
                submitSegmentsToTlas(nodes, segCount, cylBands, leadBinding,
                        mobBlockLight, holderBlockLight, mobSkyLight, holderSkyLight);
            }
            return;
        }

        // 2. Vulkan Rasterization / Hybrid fallback path using KTX2 2D BC7_SRGB slice view
        if (poseStack == null) return;
        renderRasterFallback(mob, partialTick, poseStack, leadBinding, nodes, segCount,
                mobBlockLight, holderBlockLight, mobSkyLight, holderSkyLight);
        } finally {
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                    .end(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_LEASH, _jzProfLeashStart);
        }
    }

    private static void submitSegmentsToTlas(
            double[] nodes,
            int segCount,
            BakedModelPart16[] cylBands,
            VulkanPbrMaterialManager.PbrMaterialBinding leadBinding,
            int mobBlockLight, int holderBlockLight,
            int mobSkyLight, int holderSkyLight) {
        GpuEntityModelCompiler compiler = GpuEntityModelCompiler.getInstance();
        float[] mat4 = MAT4_SCRATCH.get();
        mat4[15] = 1.0f;

        float rx = 0.0f, ry = 1.0f, rz = 0.0f;
        float prevTx = 0.0f, prevTy = 0.0f, prevTz = 0.0f;
        boolean initBasis = false;
        double cumLen = 0.0;

        for (int s = 0; s < segCount; s++) {
            int i0 = s * 3;
            int i1 = (s + 1) * 3;
            double dx = nodes[i1] - nodes[i0];
            double dy = nodes[i1 + 1] - nodes[i0 + 1];
            double dz = nodes[i1 + 2] - nodes[i0 + 2];
            double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (len < 1e-4) continue;

            double uMid = ((cumLen + len * 0.5) / UV_TILE_METERS) % 1.0;
            if (uMid < 0.0) uMid += 1.0;
            int bandIdx = Math.min(UNIT_ROPE_UV_BANDS - 1, (int) (uMid * UNIT_ROPE_UV_BANDS));
            BakedModelPart16 cyl = cylBands[bandIdx];
            cumLen += len;
            if (cyl == null || cyl.getStaticBoneBlas() == null || !cyl.getStaticBoneBlas().isBuilt()) continue;

            float tx = (float) (dx / len);
            float ty = (float) (dy / len);
            float tz = (float) (dz / len);

            float bendOverlap = 0.0f;
            if (!initBasis) {
                float refX = (Math.abs(ty) < 0.92f) ? 0.0f : 1.0f;
                float refY = (Math.abs(ty) < 0.92f) ? 1.0f : 0.0f;
                rx = refY * tz;
                ry = -refX * tz;
                rz = refX * ty - refY * tx;
                initBasis = true;
            } else {
                float cosBend = Math.max(-0.99f, Math.min(1.0f, prevTx * tx + prevTy * ty + prevTz * tz));
                float sinHalf = (float) Math.sqrt(Math.max(0.0, (1.0 - cosBend) * 0.5));
                float cosHalf = (float) Math.sqrt(Math.max(1e-4, (1.0 + cosBend) * 0.5));
                bendOverlap = ROPE_RADIUS * Math.min(2.0f, sinHalf / cosHalf);

                float dot = rx * tx + ry * ty + rz * tz;
                rx -= tx * dot;
                ry -= ty * dot;
                rz -= tz * dot;
            }
            prevTx = tx;
            prevTy = ty;
            prevTz = tz;

            float rLen = (float) Math.sqrt(rx * rx + ry * ry + rz * rz);
            if (rLen < 1e-4f) {
                rx = 1.0f;
                ry = 0.0f; rz = 0.0f;
                rLen = 1.0f;
            }
            rx /= rLen;
            ry /= rLen; rz /= rLen;

            float ux = ty * rz - tz * ry;
            float uy = tz * rx - tx * rz;
            float uz = tx * ry - ty * rx;

            // Seal outer curve joints mathematically (exact miter overlap = R * tan(bend/2) + base seam margin)
            // so adjacent 64-sided rope segments form one continuous, gap-free braided body at every curve angle.
            float halfLen = (float) (len * 0.5 + Math.max(ROPE_RADIUS * 0.35f, bendOverlap + 0.006f));
            float midX = (float) ((nodes[i0] + nodes[i1]) * 0.5);
            float midY = (float) ((nodes[i0 + 1] + nodes[i1 + 1]) * 0.5);
            float midZ = (float) ((nodes[i0 + 2] + nodes[i1 + 2]) * 0.5);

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

            float frac = (s + 0.5f) / Math.max(1, segCount);
            int bLight = (int) Mth.lerp(frac, (float) mobBlockLight, (float) holderBlockLight);
            int sLight = (int) Mth.lerp(frac, (float) mobSkyLight, (float) holderSkyLight);
            int packedLight = ((sLight & 0xF) << 20) | ((bLight & 0xF) << 4);

            compiler.submitWorldPbrMeshInstance(
                    cyl, mat4, leadBinding, packedLight, OverlayTexture.NO_OVERLAY,
                    1.0f, 1.0f, 1.0f, 1.0f);
        }
    }

    private static void renderRasterFallback(
            Mob mob,
            float partialTick,
            PoseStack poseStack,
            VulkanPbrMaterialManager.PbrMaterialBinding leadBinding,
            double[] nodes,
            int segCount,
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
        float[] pm = MklMath.extractMatrix4x4ColMajor(poseStack.last().pose());

        int prevTex = RenderSystem.getShaderTexture(0);
        RenderSystem.setShader(GameRenderer::getPositionColorTexLightmapShader);
        RenderSystem.setShaderTexture(0, ktx2TexId);
        RenderSystem.enableDepthTest();

        BufferBuilder bb = Tesselator.getInstance().getBuilder();
        bb.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP);

        float rx = 0.0f, ry = 1.0f, rz = 0.0f;
        boolean init = false;
        double cumLen = 0.0;
        for (int s = 0; s < segCount; s++) {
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

            float u0 = (float) (cumLen / UV_TILE_METERS);
            float u1 = (float) ((cumLen + len) / UV_TILE_METERS);
            cumLen += len;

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
            ry /= rLen; rz /= rLen;
            float ux = ty * rz - tz * ry;
            float uy = tz * rx - tx * rz;
            float uz = tx * ry - ty * rx;

            float frac = (s + 0.5f) / Math.max(1, segCount);
            int bLight = (int) Mth.lerp(frac, (float) mobBlockLight, (float) holderBlockLight);
            int sLight = (int) Mth.lerp(frac, (float) mobSkyLight, (float) holderSkyLight);
            int uv2 = ((sLight & 0xF) << 20) | ((bLight & 0xF) << 4);

            for (int f = 0; f < CYLINDER_SIDES; f++) {
                float c0 = COS_TABLE[f], s0 = SIN_TABLE[f];
                float c1 = COS_TABLE[f + 1], s1 = SIN_TABLE[f + 1];

                float ox0 = rx * c0 + ux * s0, oy0 = ry * c0 + uy * s0, oz0 = rz * c0 + uz * s0;
                float ox1 = rx * c1 + ux * s1, oy1 = ry * c1 + uy * s1, oz1 = rz * c1 + uz * s1;
                float v0 = (float) f / CYLINDER_SIDES;
                float v1 = (float) (f + 1) / CYLINDER_SIDES;

                emitTransformedRopeVertex(bb, pm, x0 + ox0, y0 + oy0, z0 + oz0, u0, v0, uv2);
                emitTransformedRopeVertex(bb, pm, x1 + ox0, y1 + oy0, z1 + oz0, u1, v0, uv2);
                emitTransformedRopeVertex(bb, pm, x1 + ox1, y1 + oy1, z1 + oz1, u1, v1, uv2);
                emitTransformedRopeVertex(bb, pm, x0 + ox1, y0 + oy1, z0 + oz1, u0, v1, uv2);
            }
        }

        BufferUploader.drawWithShader(bb.end());
        RenderSystem.setShaderTexture(0, prevTex);
        poseStack.popPose();
    }

    private static void emitTransformedRopeVertex(BufferBuilder bb, float[] pm, float x, float y, float z,
                                                  float u, float v, int uv2) {
        double wx = pm[0] * x + pm[4] * y + pm[8] * z + pm[12];
        double wy = pm[1] * x + pm[5] * y + pm[9] * z + pm[13];
        double wz = pm[2] * x + pm[6] * y + pm[10] * z + pm[14];
        bb.vertex(wx, wy, wz).color(255, 255, 255, 255).uv(u, v).uv2(uv2).endVertex();
    }
}
