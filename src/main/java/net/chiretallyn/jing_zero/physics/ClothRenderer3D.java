package net.chiretallyn.jing_zero.physics;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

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

    private ClothRenderer3D() {
    }

    public static double[] getNodeScratch() {
        return SIM_NODE_SCRATCH.get();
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
