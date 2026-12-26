package net.chiretallyn.jing_zero.entity;

import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import net.chiretallyn.jing_zero.ui.video.JZVideoConfig;
import net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader;
import net.minecraft.client.renderer.block.model.BlockElement;
import net.minecraft.client.renderer.block.model.BlockElementFace;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.core.Direction;
import org.joml.Vector3f;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

/**
 * Watertight 2D-to-3D Item Silhouette Mesh Extractor dynamically scaled to
 * {@link JZVideoConfig#baseTextureMipLevel} (Mip 0 = 1024px .. Mip 6 = 16px).
 * <p>
 * Emits greedy-merged <b>solid FRONT (+Z), BACK (-Z), and extruded SIDE (UP/DOWN/WEST/EAST)</b>
 * quads directly from the exact same binary solid mask {@code solid[gw * gh]}. Because front,
 * back, and side walls share exact boundary coordinates and interior-inset UVs, the resulting
 * 3D item mesh is a 100% closed watertight manifold with ZERO transparent/faded edge slits
 * even under FP16 UV quantization and across every mip resolution (16x..1024x).
 */
public final class Item2DMeshExtractor {

    public static final float ITEM_MIN_Z_16 = 7.5F;
    public static final float ITEM_MAX_Z_16 = 8.5F;
    public static final int DEFAULT_ALPHA_THRESHOLD = 128;

    private Item2DMeshExtractor() {
    }

    /**
     * Returns the current Video Settings active base texture mip level clamped to {@code [0..6]}.
     */
    public static int resolveActiveBaseMipLevel() {
        try {
            return Math.max(0, Math.min(6, JZVideoConfig.getInstance().baseTextureMipLevel));
        } catch (Throwable ignored) {
            return 0;
        }
    }

    /**
     * Loads the KTX2 diffuse alpha mask for an item name (e.g. {@code "diamond_sword"}) at the
     * exact requested mip level ({@code 0 = 1024px .. 6 = 16px}).
     */
    public static Ktx2TextureLoader.AlphaMaskGrid loadKtx2ItemMaskAtMip(String itemName, int targetMipLevel) {
        if (itemName == null || itemName.isEmpty() || itemName.contains("..")) {
            return null;
        }
        String clean = itemName.startsWith("item/") ? itemName.substring("item/".length()) : itemName;
        int colon = clean.indexOf(':');
        if (colon >= 0) {
            clean = clean.substring(colon + 1);
            if (clean.startsWith("item/")) {
                clean = clean.substring("item/".length());
            }
        }
        if (clean.isEmpty() || clean.contains("..")) {
            return null;
        }
        String[] relPaths = {
                "assets/jing_zero/textures/item/" + clean + "/" + clean + "_diffuseOriginal.ktx2",
                "assets/jing_zero/textures/item/" + clean + "/" + clean + "_diffuse.ktx2"
        };
        for (String rel : relPaths) {
            byte[] bytes = readResourceBytes(rel);
            if (bytes != null) {
                Ktx2TextureLoader.AlphaMaskGrid grid =
                        Ktx2TextureLoader.decodeSolidAlphaMaskAtMip(bytes, targetMipLevel, DEFAULT_ALPHA_THRESHOLD);
                if (grid != null) {
                    return grid;
                }
            }
        }
        return null;
    }

    private static byte[] readResourceBytes(String relPath) {
        try (InputStream is = Item2DMeshExtractor.class.getResourceAsStream("/" + relPath)) {
            if (is != null) {
                return is.readAllBytes();
            }
        } catch (Throwable ignored) {
        }
        try {
            Path p = Path.of("src", "main", "resources", relPath);
            if (Files.isRegularFile(p)) {
                return Files.readAllBytes(p);
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * Removes only isolated 1-pixel floating dust (0 of 8 neighbors solid) on HD grids ({@code >16px})
     * so diagonal sword/arrow tips stay razor-sharp without floating artifacts.
     */
    public static boolean[] cleanMask(boolean[] rawSolid, int gw, int gh) {
        boolean[] solid = rawSolid.clone();
        if (gw <= 16 && gh <= 16) {
            return solid;
        }
        for (int y = 0; y < gh; y++) {
            int row = y * gw;
            for (int x = 0; x < gw; x++) {
                if (!rawSolid[row + x]) continue;
                int neighbors = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = y + dy;
                    if (ny < 0 || ny >= gh) continue;
                    int nRow = ny * gw;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0) continue;
                        int nx = x + dx;
                        if (nx >= 0 && nx < gw && rawSolid[nRow + nx]) {
                            neighbors++;
                            break;
                        }
                    }
                    if (neighbors > 0) break;
                }
                if (neighbors == 0) {
                    solid[row + x] = false;
                }
            }
        }
        return solid;
    }

    /**
     * Computes greedy 2D maximal solid rectangles covering every {@code solid[y * gw + x] == true} cell.
     * Returned rectangles are {@code [gx0, gy0, gx1, gy1]} (exclusive end) in grid coordinates.
     */
    public static List<int[]> computeGreedySolidRects(boolean[] solid, int gw, int gh) {
        boolean[] visited = new boolean[gw * gh];
        List<int[]> rects = new ArrayList<>(Math.max(16, gw));
        for (int gy = 0; gy < gh; gy++) {
            int rowBase = gy * gw;
            for (int gx = 0; gx < gw; gx++) {
                int idx = rowBase + gx;
                if (!solid[idx] || visited[idx]) {
                    continue;
                }
                int w = 1;
                while (gx + w < gw && solid[rowBase + gx + w] && !visited[rowBase + gx + w]) {
                    w++;
                }
                int h = 1;
                outer:
                while (gy + h < gh) {
                    int r = (gy + h) * gw;
                    for (int dx = 0; dx < w; dx++) {
                        if (!solid[r + gx + dx] || visited[r + gx + dx]) {
                            break outer;
                        }
                    }
                    h++;
                }
                for (int dy = 0; dy < h; dy++) {
                    int r = (gy + dy) * gw;
                    Arrays.fill(visited, r + gx, r + gx + w, true);
                }
                rects.add(new int[]{gx, gy, gx + w, gy + h});
            }
        }
        return rects;
    }

    /**
     * Builds watertight Minecraft {@link BlockElement}s (greedy front/back + extruded side walls)
     * directly from {@code solid[gw * gh]} for {@link net.minecraft.client.renderer.block.model.ItemModelGenerator}.
     */
    public static List<BlockElement> buildWatertightBlockElements(
            int layerIndex, String textureKey, boolean[] rawSolid, int gw, int gh) {
        List<BlockElement> elements = Lists.newArrayList();
        if (rawSolid == null || gw <= 0 || gh <= 0) {
            return elements;
        }
        boolean[] solid = cleanMask(rawSolid, gw, gh);
        float cellW = 16.0F / (float) gw;
        float cellH = 16.0F / (float) gh;
        // Exact half-texel center clamping guarantees all 4 bilinear taps stay inside solid texels
        // across every mip resolution (16px..1024px) and is bit-exact in IEEE 754 FP16.
        float uvInsetX = cellW * 0.5F;
        float uvInsetY = cellH * 0.5F;

        // 1. Greedy-merged solid FRONT (+Z) & BACK (-Z) rectangles matching exact silhouette mask
        List<int[]> rects = computeGreedySolidRects(solid, gw, gh);
        for (int[] rect : rects) {
            float x0 = rect[0] * cellW;
            float x1 = rect[2] * cellW;
            float yTop = 16.0F - rect[1] * cellH;
            float yBot = 16.0F - rect[3] * cellH;
            float u0 = x0 + uvInsetX;
            float u1 = x1 - uvInsetX;
            if (u1 < u0) {
                u0 = u1 = 0.5F * (x0 + x1);
            }
            float v0 = rect[1] * cellH + uvInsetY;
            float v1 = rect[3] * cellH - uvInsetY;
            if (v1 < v0) {
                v0 = v1 = 0.5F * (rect[1] + rect[3]) * cellH;
            }
            Map<Direction, BlockElementFace> fb = Maps.newHashMap();
            fb.put(Direction.SOUTH, new BlockElementFace(null, layerIndex, textureKey, new BlockFaceUV(new float[]{u0, v0, u1, v1}, 0)));
            fb.put(Direction.NORTH, new BlockElementFace(null, layerIndex, textureKey, new BlockFaceUV(new float[]{u1, v0, u0, v1}, 0)));
            elements.add(new BlockElement(new Vector3f(x0, yBot, ITEM_MIN_Z_16), new Vector3f(x1, yTop, ITEM_MAX_Z_16), fb, null, true));
        }

        // 2. Greedy horizontal boundary walls (UP / DOWN)
        for (int gy = 0; gy < gh; gy++) {
            int row = gy * gw;
            int upStart = -1;
            int downStart = -1;
            for (int gx = 0; gx <= gw; gx++) {
                boolean cur = (gx < gw) && solid[row + gx];
                boolean needUp = cur && (gy == 0 || !solid[(gy - 1) * gw + gx]);
                boolean needDown = cur && (gy == gh - 1 || !solid[(gy + 1) * gw + gx]);

                if (needUp) {
                    if (upStart < 0) upStart = gx;
                } else if (upStart >= 0) {
                    addHorizontalSpanElement(elements, layerIndex, textureKey, Direction.UP, upStart, gx, gy, cellW, cellH, uvInsetX);
                    upStart = -1;
                }

                if (needDown) {
                    if (downStart < 0) downStart = gx;
                } else if (downStart >= 0) {
                    addHorizontalSpanElement(elements, layerIndex, textureKey, Direction.DOWN, downStart, gx, gy, cellW, cellH, uvInsetX);
                    downStart = -1;
                }
            }
        }

        // 3. Greedy vertical boundary walls (WEST / EAST)
        for (int gx = 0; gx < gw; gx++) {
            int westStart = -1;
            int eastStart = -1;
            for (int gy = 0; gy <= gh; gy++) {
                boolean cur = (gy < gh) && solid[gy * gw + gx];
                boolean needWest = cur && (gx == 0 || !solid[gy * gw + (gx - 1)]);
                boolean needEast = cur && (gx == gw - 1 || !solid[gy * gw + (gx + 1)]);

                if (needWest) {
                    if (westStart < 0) westStart = gy;
                } else if (westStart >= 0) {
                    addVerticalSpanElement(elements, layerIndex, textureKey, Direction.WEST, gx, westStart, gy, cellW, cellH, uvInsetY);
                    westStart = -1;
                }

                if (needEast) {
                    if (eastStart < 0) eastStart = gy;
                } else if (eastStart >= 0) {
                    addVerticalSpanElement(elements, layerIndex, textureKey, Direction.EAST, gx, eastStart, gy, cellW, cellH, uvInsetY);
                    eastStart = -1;
                }
            }
        }

        return elements;
    }

    private static void addHorizontalSpanElement(
            List<BlockElement> out, int layerIndex, String textureKey,
            Direction dir, int gx0, int gx1, int gy,
            float cellW, float cellH, float uvInsetX) {
        float x0 = gx0 * cellW;
        float x1 = gx1 * cellW;
        float fy = (dir == Direction.UP) ? (16.0F - gy * cellH) : (16.0F - (gy + 1) * cellH);

        float u0 = x0 + uvInsetX;
        float u1 = x1 - uvInsetX;
        if (u1 < u0) {
            u0 = u1 = 0.5F * (x0 + x1);
        }
        float vMid = (gy + 0.5F) * cellH;

        Map<Direction, BlockElementFace> faces = Maps.newHashMap();
        faces.put(dir, new BlockElementFace(null, layerIndex, textureKey, new BlockFaceUV(new float[]{u0, vMid, u1, vMid}, 0)));
        out.add(new BlockElement(new Vector3f(x0, fy, ITEM_MIN_Z_16), new Vector3f(x1, fy, ITEM_MAX_Z_16), faces, null, true));
    }

    private static void addVerticalSpanElement(
            List<BlockElement> out, int layerIndex, String textureKey,
            Direction dir, int gx, int gy0, int gy1,
            float cellW, float cellH, float uvInsetY) {
        float xPos = (dir == Direction.WEST) ? gx * cellW : (gx + 1) * cellW;
        float y0 = 16.0F - gy1 * cellH;
        float y1 = 16.0F - gy0 * cellH;

        float uMid = (gx + 0.5F) * cellW;
        float v0 = gy0 * cellH + uvInsetY;
        float v1 = gy1 * cellH - uvInsetY;
        if (v1 < v0) {
            v0 = v1 = 0.5F * (gy0 + gy1) * cellH;
        }

        Map<Direction, BlockElementFace> faces = Maps.newHashMap();
        faces.put(dir, new BlockElementFace(null, layerIndex, textureKey, new BlockFaceUV(new float[]{uMid, v0, uMid, v1}, 0)));
        out.add(new BlockElement(new Vector3f(xPos, y0, ITEM_MIN_Z_16), new Vector3f(xPos, y1, ITEM_MAX_Z_16), faces, null, true));
    }

    /**
     * Builds a 100% watertight raw GPU triangle mesh (in Minecraft {@code [0..1]} item model space
     * with normalized {@code [0..1]} KTX2 UVs) at the exact requested mip level for direct HWRT BLAS baking.
     */
    public static RawItemMesh tryBuildWatertightItemMesh(String itemName, int targetMipLevel) {
        Ktx2TextureLoader.AlphaMaskGrid grid = loadKtx2ItemMaskAtMip(itemName, targetMipLevel);
        if (grid == null) {
            return null;
        }
        return buildWatertightRawMesh(grid.solid(), grid.width(), grid.height());
    }

    /**
     * Builds a watertight closed 3D manifold mesh from any binary {@code solid[gw * gh]} mask
     * with normalized {@code [0..1]} UVs.
     */
    public static RawItemMesh buildWatertightRawMesh(boolean[] rawSolid, int gw, int gh) {
        return buildWatertightRawMeshInAtlasRect(rawSolid, gw, gh, 0.0f, 0.0f, 1.0f, 1.0f);
    }

    /**
     * Builds a watertight closed 3D manifold mesh from any binary {@code solid[gw * gh]} mask,
     * mapping UVs into {@code [uMin..uMax, vMin..vMax]} with exact half-texel center clamping
     * ({@code (g + 0.5) / dim}) so all 4 bilinear taps remain strictly inside solid texels and
     * FP16 UV quantization is bit-exact across all power-of-two mip levels (16px..1024px).
     */
    public static RawItemMesh buildWatertightRawMeshInAtlasRect(
            boolean[] rawSolid, int gw, int gh,
            float uMin, float vMin, float uMax, float vMax) {
        if (rawSolid == null || gw <= 0 || gh <= 0) {
            return null;
        }
        boolean[] solid = cleanMask(rawSolid, gw, gh);
        List<int[]> rects = computeGreedySolidRects(solid, gw, gh);
        if (rects.isEmpty()) {
            return null;
        }

        // Count boundary spans for exact allocation
        List<int[]> hSpans = new ArrayList<>(gw * 2); // [dirSign (+1=UP, -1=DOWN), gx0, gx1, gy]
        for (int gy = 0; gy < gh; gy++) {
            int row = gy * gw;
            int upStart = -1;
            int downStart = -1;
            for (int gx = 0; gx <= gw; gx++) {
                boolean cur = (gx < gw) && solid[row + gx];
                boolean needUp = cur && (gy == 0 || !solid[(gy - 1) * gw + gx]);
                boolean needDown = cur && (gy == gh - 1 || !solid[(gy + 1) * gw + gx]);
                if (needUp) {
                    if (upStart < 0) upStart = gx;
                } else if (upStart >= 0) {
                    hSpans.add(new int[]{1, upStart, gx, gy});
                    upStart = -1;
                }
                if (needDown) {
                    if (downStart < 0) downStart = gx;
                } else if (downStart >= 0) {
                    hSpans.add(new int[]{-1, downStart, gx, gy});
                    downStart = -1;
                }
            }
        }

        List<int[]> vSpans = new ArrayList<>(gh * 2); // [dirSign (-1=WEST, +1=EAST), gx, gy0, gy1]
        for (int gx = 0; gx < gw; gx++) {
            int westStart = -1;
            int eastStart = -1;
            for (int gy = 0; gy <= gh; gy++) {
                boolean cur = (gy < gh) && solid[gy * gw + gx];
                boolean needWest = cur && (gx == 0 || !solid[gy * gw + (gx - 1)]);
                boolean needEast = cur && (gx == gw - 1 || !solid[gy * gw + (gx + 1)]);
                if (needWest) {
                    if (westStart < 0) westStart = gy;
                } else if (westStart >= 0) {
                    vSpans.add(new int[]{-1, gx, westStart, gy});
                    westStart = -1;
                }
                if (needEast) {
                    if (eastStart < 0) eastStart = gy;
                } else if (eastStart >= 0) {
                    vSpans.add(new int[]{1, gx, eastStart, gy});
                    eastStart = -1;
                }
            }
        }

        int totalQuads = rects.size() * 2 + hSpans.size() + vSpans.size();
        int vCount = totalQuads * 4;
        int iCount = totalQuads * 6;
        float[] px = new float[vCount];
        float[] py = new float[vCount];
        float[] pz = new float[vCount];
        float[] nx = new float[vCount];
        float[] ny = new float[vCount];
        float[] nz = new float[vCount];
        float[] u = new float[vCount];
        float[] v = new float[vCount];
        int[] idx = new int[iCount];

        final float invW = 1.0f / (float) gw;
        final float invH = 1.0f / (float) gh;
        final float uSpan = uMax - uMin;
        final float vSpan = vMax - vMin;
        final float zMin = ITEM_MIN_Z_16 / 16.0f; // 0.46875f
        final float zMax = ITEM_MAX_Z_16 / 16.0f; // 0.53125f

        int vc = 0;
        int ic = 0;

        // Front (+Z) & Back (-Z) solid rectangles with exact half-texel center UV clamping
        for (int[] r : rects) {
            float x0 = r[0] * invW;
            float x1 = r[2] * invW;
            float yTop = 1.0f - r[1] * invH;
            float yBot = 1.0f - r[3] * invH;
            float u0 = uMin + ((r[0] + 0.5f) * invW) * uSpan;
            float u1 = uMin + ((r[2] - 0.5f) * invW) * uSpan;
            float vTop = vMin + ((r[1] + 0.5f) * invH) * vSpan;
            float vBot = vMin + ((r[3] - 0.5f) * invH) * vSpan;

            // Front (+Z, CCW from +Z)
            vc = emitQuad(px, py, pz, nx, ny, nz, u, v, idx, vc, ic,
                    x0, yBot, zMax, u0, vBot,
                    x1, yBot, zMax, u1, vBot,
                    x1, yTop, zMax, u1, vTop,
                    x0, yTop, zMax, u0, vTop,
                    0f, 0f, 1f);
            ic += 6;

            // Back (-Z, CCW from -Z)
            vc = emitQuad(px, py, pz, nx, ny, nz, u, v, idx, vc, ic,
                    x1, yBot, zMin, u1, vBot,
                    x0, yBot, zMin, u0, vBot,
                    x0, yTop, zMin, u0, vTop,
                    x1, yTop, zMin, u1, vTop,
                    0f, 0f, -1f);
            ic += 6;
        }

        // UP (+Y) & DOWN (-Y) side walls
        for (int[] hs : hSpans) {
            boolean isUp = hs[0] > 0;
            float x0 = hs[1] * invW;
            float x1 = hs[2] * invW;
            int gy = hs[3];
            float fy = isUp ? (1.0f - gy * invH) : (1.0f - (gy + 1) * invH);
            float u0 = uMin + ((hs[1] + 0.5f) * invW) * uSpan;
            float u1 = uMin + ((hs[2] - 0.5f) * invW) * uSpan;
            float vMid = vMin + ((gy + 0.5f) * invH) * vSpan;

            if (isUp) {
                vc = emitQuad(px, py, pz, nx, ny, nz, u, v, idx, vc, ic,
                        x0, fy, zMax, u0, vMid,
                        x1, fy, zMax, u1, vMid,
                        x1, fy, zMin, u1, vMid,
                        x0, fy, zMin, u0, vMid,
                        0f, 1f, 0f);
            } else {
                vc = emitQuad(px, py, pz, nx, ny, nz, u, v, idx, vc, ic,
                        x0, fy, zMin, u0, vMid,
                        x1, fy, zMin, u1, vMid,
                        x1, fy, zMax, u1, vMid,
                        x0, fy, zMax, u0, vMid,
                        0f, -1f, 0f);
            }
            ic += 6;
        }

        // WEST (-X) & EAST (+X) side walls
        for (int[] vs : vSpans) {
            boolean isEast = vs[0] > 0;
            int gx = vs[1];
            float fx = isEast ? ((gx + 1) * invW) : (gx * invW);
            float yBot = 1.0f - vs[3] * invH;
            float yTop = 1.0f - vs[2] * invH;
            float uMid = uMin + ((gx + 0.5f) * invW) * uSpan;
            float vTop = vMin + ((vs[2] + 0.5f) * invH) * vSpan;
            float vBot = vMin + ((vs[3] - 0.5f) * invH) * vSpan;

            if (isEast) {
                vc = emitQuad(px, py, pz, nx, ny, nz, u, v, idx, vc, ic,
                        fx, yBot, zMax, uMid, vBot,
                        fx, yBot, zMin, uMid, vBot,
                        fx, yTop, zMin, uMid, vTop,
                        fx, yTop, zMax, uMid, vTop,
                        1f, 0f, 0f);
            } else {
                vc = emitQuad(px, py, pz, nx, ny, nz, u, v, idx, vc, ic,
                        fx, yBot, zMin, uMid, vBot,
                        fx, yBot, zMax, uMid, vBot,
                        fx, yTop, zMax, uMid, vTop,
                        fx, yTop, zMin, uMid, vTop,
                        -1f, 0f, 0f);
            }
            ic += 6;
        }

        return new RawItemMesh(gw, gh, rects.size(), hSpans.size() + vSpans.size(),
                px, py, pz, nx, ny, nz, u, v, idx, vc, ic);
    }

    /**
     * Downsamples an arbitrary RGBA sprite mask (e.g. a non-KTX2 vanilla or modded {@code NativeImage}
     * first frame) to the target resolution implied by {@code targetMipLevel} (0=1024px .. 6=16px),
     * capped at the sprite's native resolution so lower-res sprites are never artificially upscaled.
     */
    public static Ktx2TextureLoader.AlphaMaskGrid buildSpriteMaskAtMip(
            int[] abgrPixels, int srcW, int srcH, int targetMipLevel, int alphaThreshold) {
        if (abgrPixels == null || srcW <= 0 || srcH <= 0 || abgrPixels.length < srcW * srcH) {
            return null;
        }
        int clampedMip = Math.max(0, Math.min(6, targetMipLevel));
        int maxRes = 1024 >> clampedMip; // 1024, 512, 256, 128, 64, 32, 16
        int dstW = Math.max(1, Math.min(srcW, maxRes));
        int dstH = Math.max(1, Math.min(srcH, maxRes));
        boolean[] solid = new boolean[dstW * dstH];
        int solidCount = 0;
        if (dstW == srcW && dstH == srcH) {
            for (int i = 0; i < solid.length; i++) {
                int a = (abgrPixels[i] >>> 24) & 0xFF;
                if (a >= alphaThreshold) {
                    solid[i] = true;
                    solidCount++;
                }
            }
        } else {
            for (int dy = 0; dy < dstH; dy++) {
                int sy0 = (int) (((long) dy * srcH) / dstH);
                int sy1 = Math.max(sy0 + 1, (int) (((long) (dy + 1) * srcH) / dstH));
                for (int dx = 0; dx < dstW; dx++) {
                    int sx0 = (int) (((long) dx * srcW) / dstW);
                    int sx1 = Math.max(sx0 + 1, (int) (((long) (dx + 1) * srcW) / dstW));
                    int alphaSum = 0;
                    int samples = 0;
                    for (int sy = sy0; sy < sy1 && sy < srcH; sy++) {
                        int row = sy * srcW;
                        for (int sx = sx0; sx < sx1 && sx < srcW; sx++) {
                            alphaSum += (abgrPixels[row + sx] >>> 24) & 0xFF;
                            samples++;
                        }
                    }
                    if (samples > 0 && (alphaSum / samples) >= alphaThreshold) {
                        solid[dy * dstW + dx] = true;
                        solidCount++;
                    }
                }
            }
        }
        if (solidCount == 0) {
            return null;
        }
        return new Ktx2TextureLoader.AlphaMaskGrid(dstW, dstH, clampedMip, solid);
    }

    private static int emitQuad(
            float[] px, float[] py, float[] pz,
            float[] nx, float[] ny, float[] nz,
            float[] u, float[] v, int[] idx,
            int baseV, int baseI,
            float x0, float y0, float z0, float u0, float v0,
            float x1, float y1, float z1, float u1, float v1,
            float x2, float y2, float z2, float u2, float v2,
            float x3, float y3, float z3, float u3, float v3,
            float fnx, float fny, float fnz) {
        px[baseV] = x0;
        py[baseV] = y0;
        pz[baseV] = z0;
        u[baseV] = u0;
        v[baseV] = v0;
        nx[baseV] = fnx;
        ny[baseV] = fny;
        nz[baseV] = fnz;
        px[baseV + 1] = x1;
        py[baseV + 1] = y1;
        pz[baseV + 1] = z1;
        u[baseV + 1] = u1;
        v[baseV + 1] = v1;
        nx[baseV + 1] = fnx;
        ny[baseV + 1] = fny;
        nz[baseV + 1] = fnz;
        px[baseV + 2] = x2;
        py[baseV + 2] = y2;
        pz[baseV + 2] = z2;
        u[baseV + 2] = u2;
        v[baseV + 2] = v2;
        nx[baseV + 2] = fnx;
        ny[baseV + 2] = fny;
        nz[baseV + 2] = fnz;
        px[baseV + 3] = x3;
        py[baseV + 3] = y3;
        pz[baseV + 3] = z3;
        u[baseV + 3] = u3;
        v[baseV + 3] = v3;
        nx[baseV + 3] = fnx;
        ny[baseV + 3] = fny;
        nz[baseV + 3] = fnz;

        idx[baseI] = baseV;
        idx[baseI + 1] = baseV + 1;
        idx[baseI + 2] = baseV + 2;
        idx[baseI + 3] = baseV;
        idx[baseI + 4] = baseV + 2;
        idx[baseI + 5] = baseV + 3;
        return baseV + 4;
    }

    public record RawItemMesh(
            int gridWidth,
            int gridHeight,
            int frontBackRectCount,
            int sideSpanCount,
            float[] posX,
            float[] posY,
            float[] posZ,
            float[] normX,
            float[] normY,
            float[] normZ,
            float[] u,
            float[] v,
            int[] indices,
            int vertexCount,
            int indexCount) {
    }
}
