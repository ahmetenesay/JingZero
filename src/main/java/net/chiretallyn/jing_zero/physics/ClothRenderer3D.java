package net.chiretallyn.jing_zero.physics;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.chiretallyn.jing_zero.entity.GpuEntityModelCompiler;
import net.chiretallyn.jing_zero.memory.TbbArena;
import net.chiretallyn.jing_zero.shader.ShaderSystem;
import net.chiretallyn.jing_zero.vulkan.VulkanContext;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanBLAS;
import net.chiretallyn.jing_zero.vulkan.rt.VulkanTLAS;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * <h1>ClothRenderer3D</h1>
 * Renders {@link BepuClothGrid} simulated volumetric 3D cloth meshes (Banners &amp; Player Capes)
 * with bicubic Catmull-Rom surface interpolation up to {@code 256 (length) x 128 (width) x 16 (thickness)}
 * resolution (distance-adaptive LOD so close-up views render full volumetric detail while distant cloth stays fast).
 */
public final class ClothRenderer3D {

    private static final int MAX_RENDER_GRID = 33 * 17; // >= (32+1)*(16+1)
    private static final ThreadLocal<double[]> SIM_NODE_SCRATCH =
            ThreadLocal.withInitial(() -> new double[BepuClothGrid.TOTAL_SIM_NODES * 3]);
    private static final ThreadLocal<float[]> PX_SCRATCH = ThreadLocal.withInitial(() -> new float[MAX_RENDER_GRID]);
    private static final ThreadLocal<float[]> PY_SCRATCH = ThreadLocal.withInitial(() -> new float[MAX_RENDER_GRID]);
    private static final ThreadLocal<float[]> PZ_SCRATCH = ThreadLocal.withInitial(() -> new float[MAX_RENDER_GRID]);
    private static final ThreadLocal<float[]> NX_SCRATCH = ThreadLocal.withInitial(() -> new float[MAX_RENDER_GRID]);
    private static final ThreadLocal<float[]> NY_SCRATCH = ThreadLocal.withInitial(() -> new float[MAX_RENDER_GRID]);
    private static final ThreadLocal<float[]> NZ_SCRATCH = ThreadLocal.withInitial(() -> new float[MAX_RENDER_GRID]);
    private static final ThreadLocal<double[]> TMP3_SCRATCH = ThreadLocal.withInitial(() -> new double[3]);
    private static final ThreadLocal<double[]> COLX_SCRATCH = ThreadLocal.withInitial(() -> new double[4]);
    private static final ThreadLocal<double[]> COLY_SCRATCH = ThreadLocal.withInitial(() -> new double[4]);
    private static final ThreadLocal<double[]> COLZ_SCRATCH = ThreadLocal.withInitial(() -> new double[4]);

    private static final Map<Long, CachedClothBlas> HWRT_CLOTH_BLAS_CACHE = new ConcurrentHashMap<>();
    private static volatile long hwrtClothFrameClock = 0L;

    public static void clearHwrtClothCache() {
        VulkanContext ctx = VulkanContext.getInstance();
        for (CachedClothBlas entry : HWRT_CLOTH_BLAS_CACHE.values()) {
            if (entry != null && entry.blas != null) {
                VulkanBLAS old = entry.blas;
                entry.blas = null;
                if (ctx.isInitialized()) {
                    ctx.deferCleanup(old::destroy);
                } else {
                    old.destroy();
                }
            }
        }
        HWRT_CLOTH_BLAS_CACHE.clear();
    }

    private ClothRenderer3D() {
    }

    private static boolean submitVolumetricClothToHWRT(
            long clothKey,
            float[] px, float[] py, float[] pz,
            float[] nx, float[] ny, float[] nz,
            int segL, int segW, float thickness,
            double originWorldX, double originWorldY, double originWorldZ,
            ResourceLocation texture, int packedLight,
            float uMin, float uMax, float vMin, float vMax,
            float tintR, float tintG, float tintB) {
        if (!ShaderSystem.getInstance().isWorldCompositePipelineActive()
                || ShaderSystem.getInstance().isComputePtActiveMode()) {
            return false;
        }
        GpuEntityModelCompiler compiler = GpuEntityModelCompiler.getInstance();
        if (!compiler.isWorldOrViewmodelActive()) {
            return false;
        }
        VulkanTLAS tlas = compiler.getActiveFrameTlas();
        VulkanContext ctx = VulkanContext.getInstance();
        if (tlas == null || !ctx.isInitialized() || !ctx.isRayTracingEnabled()) {
            return false;
        }

        // Resolve banner/cloth PBR material first: Minecraft's banner_base.png is a stitched atlas sprite
        // (not a standalone GL texture), so falling back to blocksAtlas sampled black/random atlas pixels!
        // Use 1K PBR white_wool (tinted by banner dye RGB) so banners render as vivid waving PBR wool.
        VulkanPbrMaterialManager.PbrMaterialBinding clothPbrBind = null;
        boolean isBannerTex = (texture != null && texture.getPath() != null && texture.getPath().contains("banner"));
        if (isBannerTex) {
            var wool = VulkanPbrMaterialManager.getInstance().resolveMaterial("white_wool", 0);
            if (wool != null && wool.has5ChannelArray()) {
                clothPbrBind = wool;
            }
        }

        // Resolve bindless Vulkan texture ID for non-banner cape textures
        int bindlessTexId = 0;
        VulkanTextureManager texMgr = VulkanTextureManager.getInstance();
        if (clothPbrBind == null) {
            try {
                Minecraft mc = Minecraft.getInstance();
                if (mc != null && mc.getTextureManager() != null) {
                    var texObj = mc.getTextureManager().getTexture(texture);
                    if (texObj != null) {
                        bindlessTexId = texObj.getId();
                    }
                }
            } catch (Throwable ignored) {
            }
            if (bindlessTexId <= 0 || !texMgr.hasTexture(bindlessTexId)) {
                var wool = VulkanPbrMaterialManager.getInstance().resolveMaterial("white_wool", 0);
                if (wool != null && wool.has5ChannelArray()) {
                    clothPbrBind = wool;
                }
            }
            if (clothPbrBind == null && (bindlessTexId <= 0 || !texMgr.hasTexture(bindlessTexId))) {
                try {
                    bindlessTexId = Minecraft.getInstance().getModelManager()
                            .getAtlas(net.minecraft.client.renderer.texture.TextureAtlas.LOCATION_BLOCKS).getId();
                } catch (Throwable ignored) {
                }
            }
            if (clothPbrBind == null && (bindlessTexId <= 0 || !texMgr.hasTexture(bindlessTexId))) {
                return false;
            }
        }
        // When using 1K PBR wool slice, tile full [0..1] UVs across the banner/cape instead of banner atlas sub-rect
        float effUMin = (clothPbrBind != null) ? 0.0f : uMin;
        float effUMax = (clothPbrBind != null) ? 1.0f : uMax;
        float effVMin = (clothPbrBind != null) ? 0.0f : vMin;
        float effVMax = (clothPbrBind != null) ? 1.0f : vMax;

        int rows = segL + 1;
        int cols = segW + 1;
        int faceVerts = rows * cols;
        // Front sheet + Back sheet + 4 single-layer watertight hem strips (Left, Right, Top, Bottom)
        int hemQuads = 2 * segL + 2 * segW;
        int totalVerts = faceVerts * 2 + hemQuads * 4;
        int totalTris = segL * segW * 4 + hemQuads * 2;
        if (totalVerts <= 0 || totalTris <= 0) {
            return false;
        }

        float halfT = thickness * 0.5f;
        long nowFrame = ++hwrtClothFrameClock;

        try (Arena tmp = TbbArena.ofConfined()) {
            MemorySegment posFloat32 = tmp.allocate((long) totalVerts * 12L, 4L);
            MemorySegment packed16 = tmp.allocate((long) totalVerts * 16L, 16L);

            int vCur = 0;
            // Front (+halfT) vertices [0 .. faceVerts-1]
            for (int r = 0; r < rows; r++) {
                float vCoord = effVMin + (effVMax - effVMin) * ((float) r / segL);
                for (int c = 0; c < cols; c++) {
                    float uCoord = effUMin + (effUMax - effUMin) * ((float) c / segW);
                    int i = r * cols + c;
                    writeClothVert(posFloat32, packed16, vCur++,
                            px[i] + nx[i] * halfT, py[i] + ny[i] * halfT, pz[i] + nz[i] * halfT,
                            nx[i], ny[i], nz[i], uCoord, vCoord);
                }
            }
            // Back (-halfT) vertices [faceVerts .. 2*faceVerts-1]
            for (int r = 0; r < rows; r++) {
                float vCoord = effVMin + (effVMax - effVMin) * ((float) r / segL);
                for (int c = 0; c < cols; c++) {
                    float uCoord = effUMin + (effUMax - effUMin) * ((float) c / segW);
                    int i = r * cols + c;
                    writeClothVert(posFloat32, packed16, vCur++,
                            px[i] - nx[i] * halfT, py[i] - ny[i] * halfT, pz[i] - nz[i] * halfT,
                            -nx[i], -ny[i], -nz[i], uCoord, vCoord);
                }
            }
            // Hem quads (Left, Right, Top, Bottom)
            int hemBaseVert = vCur;
            for (int r = 0; r < segL; r++) {
                float v0 = effVMin + (effVMax - effVMin) * ((float) r / segL);
                float v1 = effVMin + (effVMax - effVMin) * ((float) (r + 1) / segL);
                int l0 = r * cols, l1 = (r + 1) * cols;
                vCur = writeClothHemVerts(posFloat32, packed16, vCur, px, py, pz, nx, ny, nz, l0, l1, halfT, effUMin, v0, v1, -1f, 0f, 0f);
                int r0 = r * cols + segW, r1 = (r + 1) * cols + segW;
                vCur = writeClothHemVerts(posFloat32, packed16, vCur, px, py, pz, nx, ny, nz, r1, r0, halfT, effUMax, v1, v0, 1f, 0f, 0f);
            }
            for (int c = 0; c < segW; c++) {
                float u0 = effUMin + (effUMax - effUMin) * ((float) c / segW);
                vCur = writeClothHemVerts(posFloat32, packed16, vCur, px, py, pz, nx, ny, nz, c + 1, c, halfT, u0, effVMin, effVMin, 0f, 1f, 0f);
                int b0 = segL * cols + c;
                vCur = writeClothHemVerts(posFloat32, packed16, vCur, px, py, pz, nx, ny, nz, b0, b0 + 1, halfT, u0, effVMax, effVMax, 0f, -1f, 0f);
            }

            CachedClothBlas cached = HWRT_CLOTH_BLAS_CACHE.computeIfAbsent(clothKey, k -> new CachedClothBlas());
            cached.lastUsedFrame = nowFrame;
            boolean needsFullBuild = (cached.blas == null || cached.blas.isDestroyed()
                    || cached.vertexCount != totalVerts || cached.triangleCount != totalTris
                    || (!cached.blas.isBuilt() && !cached.blas.isPendingGpuBuild()));

            if (needsFullBuild) {
                if (cached.blas != null) {
                    VulkanBLAS old = cached.blas;
                    ctx.deferCleanup(old::destroy);
                }
                MemorySegment idx32 = tmp.allocate((long) totalTris * 12L, 4L);
                int ic = 0;
                for (int r = 0; r < segL; r++) {
                    for (int c = 0; c < segW; c++) {
                        int a = r * cols + c;
                        int b = a + 1;
                        int d = a + cols;
                        int e = d + 1;
                        // Front
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, a);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, d);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, e);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, a);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, e);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, b);
                        // Back
                        int fa = faceVerts + a, fb = faceVerts + b, fd = faceVerts + d, fe = faceVerts + e;
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, fb);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, fe);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, fd);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, fb);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, fd);
                        idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, fa);
                    }
                }
                for (int hq = 0; hq < hemQuads; hq++) {
                    int b = hemBaseVert + hq * 4;
                    idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, b);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, b + 1);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, b + 2);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, b);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, b + 2);
                    idx32.setAtIndex(ValueLayout.JAVA_INT, ic++, b + 3);
                }
                VulkanBLAS newBlas = new VulkanBLAS(ctx.getDevice(), VulkanBLAS.BuildProfile.DYNAMIC_ENTITY);
                newBlas.buildEntityMeshFromHost(posFloat32, packed16, totalVerts, idx32, totalTris);
                cached.blas = newBlas;
                cached.vertexCount = totalVerts;
                cached.triangleCount = totalTris;
            } else if (cached.blas.isBuilt()) {
                cached.blas.updateEntityVerticesInPlace(posFloat32, packed16, totalVerts);
            }

            if (cached.blas != null && cached.blas.isBuilt()) {
                int pbrFlags = (clothPbrBind != null)
                        ? (clothPbrBind.packFlagsAndSharedPhysics() | VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART)
                        : VulkanPbrMaterialManager.PBR_FLAG_IS_ENTITY_PART;
                int sliceOrTex = (clothPbrBind != null) ? clothPbrBind.topSlice() : bindlessTexId;
                int ssboSlot = compiler.recordRawWorldEntityBlas(
                        cached.blas, sliceOrTex, pbrFlags, packedLight, tintR, tintG, tintB, 1.0f);
                if (ssboSlot >= 0) {
                    float[] mat3x4 = new float[]{
                            1.0f, 0.0f, 0.0f, (float) originWorldX,
                            0.0f, 1.0f, 0.0f, (float) originWorldY,
                            0.0f, 0.0f, 1.0f, (float) originWorldZ
                    };
                    tlas.addInstance(
                            cached.blas,
                            mat3x4,
                            tlas.getInstanceCount(),
                            0xFF,
                            0,
                            sliceOrTex,
                            VulkanTLAS.INSTANCE_FLAG_SOLID_OPAQUE,
                            pbrFlags,
                            ssboSlot);
                }
            }

            // Periodically prune stale cloth BLASes (>600 frames unseen)
            if ((nowFrame & 255L) == 0L && HWRT_CLOTH_BLAS_CACHE.size() > 32) {
                var it = HWRT_CLOTH_BLAS_CACHE.entrySet().iterator();
                while (it.hasNext()) {
                    var e = it.next();
                    if (nowFrame - e.getValue().lastUsedFrame > 600L) {
                        if (e.getValue().blas != null) {
                            VulkanBLAS old = e.getValue().blas;
                            ctx.deferCleanup(old::destroy);
                        }
                        it.remove();
                    }
                }
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static void writeClothVert(
            MemorySegment posFloat32, MemorySegment packed16, int idx,
            float x, float y, float z, float nx, float ny, float nz, float u, float v) {
        long pOff = (long) idx * 12L;
        posFloat32.set(ValueLayout.JAVA_FLOAT, pOff, x);
        posFloat32.set(ValueLayout.JAVA_FLOAT, pOff + 4L, y);
        posFloat32.set(ValueLayout.JAVA_FLOAT, pOff + 8L, z);
        long mOff = (long) idx * 16L;
        packed16.set(ValueLayout.JAVA_SHORT, mOff, Float.floatToFloat16(x));
        packed16.set(ValueLayout.JAVA_SHORT, mOff + 2L, Float.floatToFloat16(y));
        packed16.set(ValueLayout.JAVA_SHORT, mOff + 4L, Float.floatToFloat16(z));
        packed16.set(ValueLayout.JAVA_SHORT, mOff + 6L, Float.floatToFloat16(u));
        packed16.set(ValueLayout.JAVA_SHORT, mOff + 8L, Float.floatToFloat16(nx));
        packed16.set(ValueLayout.JAVA_SHORT, mOff + 10L, Float.floatToFloat16(ny));
        packed16.set(ValueLayout.JAVA_SHORT, mOff + 12L, Float.floatToFloat16(nz));
        packed16.set(ValueLayout.JAVA_SHORT, mOff + 14L, Float.floatToFloat16(v));
    }

    private static int writeClothHemVerts(
            MemorySegment posFloat32, MemorySegment packed16, int vCur,
            float[] px, float[] py, float[] pz, float[] nx, float[] ny, float[] nz,
            int i0, int i1, float halfT, float u, float v0, float v1,
            float enx, float eny, float enz) {
        writeClothVert(posFloat32, packed16, vCur++,
                px[i0] - nx[i0] * halfT, py[i0] - ny[i0] * halfT, pz[i0] - nz[i0] * halfT, enx, eny, enz, u, v0);
        writeClothVert(posFloat32, packed16, vCur++,
                px[i1] - nx[i1] * halfT, py[i1] - ny[i1] * halfT, pz[i1] - nz[i1] * halfT, enx, eny, enz, u, v1);
        writeClothVert(posFloat32, packed16, vCur++,
                px[i1] + nx[i1] * halfT, py[i1] + ny[i1] * halfT, pz[i1] + nz[i1] * halfT, enx, eny, enz, u, v1);
        writeClothVert(posFloat32, packed16, vCur++,
                px[i0] + nx[i0] * halfT, py[i0] + ny[i0] * halfT, pz[i0] + nz[i0] * halfT, enx, eny, enz, u, v0);
        return vCur;
    }

    /**
     * Emits a watertight volumetric cloth sheet (front face, back face, and {@code segT}-layer side/bottom
     * thickness walls) transformed into the caller's world-relative {@link PoseStack}.
     */
    public static void renderVolumetricCloth(
            double[] simNodes,
            float thickness,
            double originWorldX, double originWorldY, double originWorldZ,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            ResourceLocation texture,
            int packedLight,
            float uMin, float uMax, float vMin, float vMax,
            float tintR, float tintG, float tintB) {
        long fallbackKey = (Double.doubleToLongBits(Math.floor(originWorldX)) * 31L
                ^ Double.doubleToLongBits(Math.floor(originWorldY)) * 131L
                ^ Double.doubleToLongBits(Math.floor(originWorldZ)) * 1009L
                ^ (texture != null ? texture.hashCode() : 0L));
        renderVolumetricCloth(fallbackKey, simNodes, thickness, originWorldX, originWorldY, originWorldZ,
                poseStack, bufferSource, texture, packedLight, uMin, uMax, vMin, vMax, tintR, tintG, tintB);
    }

    public static double[] getNodeScratch() {
        return SIM_NODE_SCRATCH.get();
    }

    public static void renderVolumetricCloth(
            long stableClothKey,
            double[] simNodes,
            float thickness,
            double originWorldX, double originWorldY, double originWorldZ,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            ResourceLocation texture,
            int packedLight,
            float uMin, float uMax, float vMin, float vMax,
            float tintR, float tintG, float tintB) {
        if (simNodes == null || poseStack == null || bufferSource == null || texture == null) return;
        long _jzProfClothStart = net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                .begin(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_CLOTH);
        try {
        Minecraft mc = Minecraft.getInstance();
        Vec3 cam = (mc != null && mc.gameRenderer != null && mc.gameRenderer.getMainCamera() != null)
                ? mc.gameRenderer.getMainCamera().getPosition()
                : new Vec3(originWorldX, originWorldY, originWorldZ);
        double dx = originWorldX - cam.x;
        double dy = originWorldY - cam.y;
        double dz = originWorldZ - cam.z;
        int[] lod = BepuClothGrid.computeLodResolution(dx * dx + dy * dy + dz * dz);
            int segL = lod[0];
            int segW = lod[1];
            int segT = lod[2];

        int rows = segL + 1;
        int cols = segW + 1;
            int totalPts = rows * cols;
            float[] px = (totalPts <= MAX_RENDER_GRID) ? PX_SCRATCH.get() : new float[totalPts];
            float[] py = (totalPts <= MAX_RENDER_GRID) ? PY_SCRATCH.get() : new float[totalPts];
            float[] pz = (totalPts <= MAX_RENDER_GRID) ? PZ_SCRATCH.get() : new float[totalPts];
            float[] nx = (totalPts <= MAX_RENDER_GRID) ? NX_SCRATCH.get() : new float[totalPts];
            float[] ny = (totalPts <= MAX_RENDER_GRID) ? NY_SCRATCH.get() : new float[totalPts];
            float[] nz = (totalPts <= MAX_RENDER_GRID) ? NZ_SCRATCH.get() : new float[totalPts];

            double[] tmp = TMP3_SCRATCH.get();
            double[] colX = COLX_SCRATCH.get();
            double[] colY = COLY_SCRATCH.get();
            double[] colZ = COLZ_SCRATCH.get();
        for (int r = 0; r < rows; r++) {
            float v = (float) r / (float) segL;
            for (int c = 0; c < cols; c++) {
                float u = (float) c / (float) segW;
                BepuClothGrid.sampleBicubicSurface(simNodes, u, v, tmp, colX, colY, colZ);
                int i = r * cols + c;
                px[i] = (float) (tmp[0] - originWorldX);
                py[i] = (float) (tmp[1] - originWorldY);
                pz[i] = (float) (tmp[2] - originWorldZ);
            }
        }

        // Compute smooth surface normals via central differences
        for (int r = 0; r < rows; r++) {
            int r0 = Math.max(0, r - 1);
            int r1 = Math.min(rows - 1, r + 1);
            for (int c = 0; c < cols; c++) {
                int c0 = Math.max(0, c - 1);
                int c1 = Math.min(cols - 1, c + 1);
                int iU0 = r * cols + c0, iU1 = r * cols + c1;
                int iV0 = r0 * cols + c, iV1 = r1 * cols + c;
                float ux = px[iU1] - px[iU0], uy = py[iU1] - py[iU0], uz = pz[iU1] - pz[iU0];
                float vx = px[iV1] - px[iV0], vy = py[iV1] - py[iV0], vz = pz[iV1] - pz[iV0];
                float cx = uy * vz - uz * vy;
                float cy = uz * vx - ux * vz;
                float cz = ux * vy - uy * vx;
                float len = (float) Math.sqrt(cx * cx + cy * cy + cz * cz);
                int idx = r * cols + c;
                if (len > 1e-6f) {
                    nx[idx] = cx / len;
                    ny[idx] = cy / len;
                    nz[idx] = cz / len;
                } else {
                    nx[idx] = 0.0f;
                    ny[idx] = 0.0f;
                    nz[idx] = 1.0f;
                }
            }
        }

            // HWRT Path: submit watertight volumetric BEPU cloth directly to VulkanTLAS with in-place BLAS refit
            // (VulkanDrawBridge discards legacy world VertexConsumer draws when HWRT is active!)
            if (submitVolumetricClothToHWRT(stableClothKey, px, py, pz, nx, ny, nz, segL, segW, thickness,
                    originWorldX, originWorldY, originWorldZ, texture, packedLight,
                    uMin, uMax, vMin, vMax, tintR, tintG, tintB)) {
                return;
            }

        VertexConsumer vc = bufferSource.getBuffer(RenderType.entitySolid(texture));
        Matrix4f poseMat = poseStack.last().pose();
        Matrix3f normMat = poseStack.last().normal();
        float halfT = thickness * 0.5f;

        // 1. Front and Back high-resolution cloth faces
        for (int r = 0; r < segL; r++) {
            float v0 = vMin + (vMax - vMin) * ((float) r / segL);
            float v1 = vMin + (vMax - vMin) * ((float) (r + 1) / segL);
            for (int c = 0; c < segW; c++) {
                float u0 = uMin + (uMax - uMin) * ((float) c / segW);
                float u1 = uMin + (uMax - uMin) * ((float) (c + 1) / segW);

                int a = r * cols + c;
                int b = a + 1;
                int d = a + cols;
                int e = d + 1;

                // Front (+normal * halfT)
                emitVertex(vc, poseMat, normMat, px[a] + nx[a] * halfT, py[a] + ny[a] * halfT, pz[a] + nz[a] * halfT,
                        tintR, tintG, tintB, u0, v0, packedLight, nx[a], ny[a], nz[a]);
                emitVertex(vc, poseMat, normMat, px[d] + nx[d] * halfT, py[d] + ny[d] * halfT, pz[d] + nz[d] * halfT,
                        tintR, tintG, tintB, u0, v1, packedLight, nx[d], ny[d], nz[d]);
                emitVertex(vc, poseMat, normMat, px[e] + nx[e] * halfT, py[e] + ny[e] * halfT, pz[e] + nz[e] * halfT,
                        tintR, tintG, tintB, u1, v1, packedLight, nx[e], ny[e], nz[e]);
                emitVertex(vc, poseMat, normMat, px[b] + nx[b] * halfT, py[b] + ny[b] * halfT, pz[b] + nz[b] * halfT,
                        tintR, tintG, tintB, u1, v0, packedLight, nx[b], ny[b], nz[b]);

                // Back (-normal * halfT, reversed winding)
                emitVertex(vc, poseMat, normMat, px[b] - nx[b] * halfT, py[b] - ny[b] * halfT, pz[b] - nz[b] * halfT,
                        tintR, tintG, tintB, u1, v0, packedLight, -nx[b], -ny[b], -nz[b]);
                emitVertex(vc, poseMat, normMat, px[e] - nx[e] * halfT, py[e] - ny[e] * halfT, pz[e] - nz[e] * halfT,
                        tintR, tintG, tintB, u1, v1, packedLight, -nx[e], -ny[e], -nz[e]);
                emitVertex(vc, poseMat, normMat, px[d] - nx[d] * halfT, py[d] - ny[d] * halfT, pz[d] - nz[d] * halfT,
                        tintR, tintG, tintB, u0, v1, packedLight, -nx[d], -ny[d], -nz[d]);
                emitVertex(vc, poseMat, normMat, px[a] - nx[a] * halfT, py[a] - ny[a] * halfT, pz[a] - nz[a] * halfT,
                        tintR, tintG, tintB, u0, v0, packedLight, -nx[a], -ny[a], -nz[a]);
            }
        }

        // 2. Volumetric thickness edge strips (up to 16 layers across thickness along left, right, and bottom hems)
        for (int t = 0; t < segT; t++) {
            float s0 = -halfT + thickness * ((float) t / segT);
            float s1 = -halfT + thickness * ((float) (t + 1) / segT);
            // Left & Right hems
            for (int r = 0; r < segL; r++) {
                float v0 = vMin + (vMax - vMin) * ((float) r / segL);
                float v1 = vMin + (vMax - vMin) * ((float) (r + 1) / segL);
                int l0 = r * cols, l1 = (r + 1) * cols;
                emitThicknessQuad(vc, poseMat, normMat, px, py, pz, nx, ny, nz, l0, l1, s0, s1,
                        tintR, tintG, tintB, uMin, v0, v1, packedLight, -1f, 0f, 0f);
                int r0 = r * cols + segW, r1 = (r + 1) * cols + segW;
                emitThicknessQuad(vc, poseMat, normMat, px, py, pz, nx, ny, nz, r1, r0, s0, s1,
                        tintR, tintG, tintB, uMax, v1, v0, packedLight, 1f, 0f, 0f);
            }
            // Top & Bottom hems
            for (int c = 0; c < segW; c++) {
                float u0 = uMin + (uMax - uMin) * ((float) c / segW);
                int t0 = c, t1 = c + 1;
                emitThicknessQuad(vc, poseMat, normMat, px, py, pz, nx, ny, nz, t1, t0, s0, s1,
                        tintR, tintG, tintB, u0, vMin, vMin, packedLight, 0f, 1f, 0f);
                int b0 = segL * cols + c, b1 = b0 + 1;
                emitThicknessQuad(vc, poseMat, normMat, px, py, pz, nx, ny, nz, b0, b1, s0, s1,
                        tintR, tintG, tintB, u0, vMax, vMax, packedLight, 0f, -1f, 0f);
            }
        }
        } finally {
            net.chiretallyn.jing_zero.profile.JzFrameProfiler.getInstance()
                    .end(net.chiretallyn.jing_zero.profile.JzFrameProfiler.SLOT_CLOTH, _jzProfClothStart);
        }
    }

    private static final class CachedClothBlas {
        VulkanBLAS blas;
        int vertexCount;
        int triangleCount;
        long lastUsedFrame;
    }

    private static void emitThicknessQuad(
            VertexConsumer vc, Matrix4f poseMat, Matrix3f normMat,
            float[] px, float[] py, float[] pz, float[] nx, float[] ny, float[] nz,
            int i0, int i1, float s0, float s1,
            float r, float g, float b, float u, float v0, float v1, int light,
            float enx, float eny, float enz) {
        emitVertex(vc, poseMat, normMat, px[i0] + nx[i0] * s0, py[i0] + ny[i0] * s0, pz[i0] + nz[i0] * s0,
                r, g, b, u, v0, light, enx, eny, enz);
        emitVertex(vc, poseMat, normMat, px[i1] + nx[i1] * s0, py[i1] + ny[i1] * s0, pz[i1] + nz[i1] * s0,
                r, g, b, u, v1, light, enx, eny, enz);
        emitVertex(vc, poseMat, normMat, px[i1] + nx[i1] * s1, py[i1] + ny[i1] * s1, pz[i1] + nz[i1] * s1,
                r, g, b, u, v1, light, enx, eny, enz);
        emitVertex(vc, poseMat, normMat, px[i0] + nx[i0] * s1, py[i0] + ny[i0] * s1, pz[i0] + nz[i0] * s1,
                r, g, b, u, v0, light, enx, eny, enz);
    }

    private static void emitVertex(
            VertexConsumer vc, Matrix4f poseMat, Matrix3f normMat,
            float x, float y, float z,
            float r, float g, float b,
            float u, float v, int packedLight,
            float nx, float ny, float nz) {
        vc.vertex(poseMat, x, y, z)
                .color(r, g, b, 1.0f)
                .uv(u, v)
                .overlayCoords(OverlayTexture.NO_OVERLAY)
                .uv2(packedLight)
                .normal(normMat, nx, ny, nz)
                .endVertex();
    }
}
