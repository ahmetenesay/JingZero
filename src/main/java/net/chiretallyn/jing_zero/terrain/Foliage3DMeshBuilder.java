package net.chiretallyn.jing_zero.terrain;

import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import net.chiretallyn.jing_zero.entity.Item2DMeshExtractor;
import net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader;
import net.minecraft.client.renderer.block.model.BlockElement;
import net.minecraft.client.renderer.block.model.BlockElementFace;
import net.minecraft.client.renderer.block.model.BlockElementRotation;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.core.Direction;
import org.joml.Vector3f;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Watertight 3D Extruded Foliage &amp; Hollow Thick-Walled Tree Leaf Geometry Builder.
 * <p>
 * Mirrors {@link Item2DMeshExtractor} for botanical block geometry across BOTH:
 * <ul>
 *   <li>Minecraft {@link BlockElement} models (via {@code BlockModelFoliage3DMixin} for Hybrid Meshlet
 *       G-Buffer, Sun Shadow Map, SWPT, and Rasterize pipelines), and</li>
 *   <li>Direct raw quad emission in {@link FullColumnGreedyMesher} (for Hardware Ray Tracing BLASes).</li>
 * </ul>
 * <p>
 * Supported 3D volumetric plant archetypes:
 * <ol>
 *   <li><b>Cross Plants</b> (grass, ferns, flowers, saplings, sugar cane, roots): two &plusmn;45&deg; extruded
 *       3D slabs ({@value #CROSS_THICK_16}/16 block thick) with greedy solid front/back faces and watertight
 *       extruded perimeter side walls from the cached texture alpha mask.</li>
 *   <li><b>4-Quad Crops</b> (wheat, carrots, potatoes, beetroots, nether wart): four parallel extruded 3D
 *       slabs at x/z = 4/16 &amp; 12/16 ({@value #CROP_THICK_16}/16 block thick) with front/back and extruded
 *       perimeter side walls.</li>
 *   <li><b>Hollow Thick-Walled Tree Leaves</b>: full 16&times;16&times;16 outer block with a hollow
 *       12&times;12&times;12 interior cavity and {@value #LEAF_WALL_THICK_16}/16 inward-extruded leafy walls
 *       (outer face + inward inner back-face + inward alpha-cutout hole rim walls) so sunlight, specular
 *       reflection, and chlorophyll subsurface transmission interact with real 3D leaf thickness.</li>
 * </ol>
 */
public final class Foliage3DMeshBuilder {

    /**
     * Cross plant extruded thickness in Minecraft 1/16 block units (~0.045 blocks = 4.5cm).
     */
    public static final float CROSS_THICK_16 = 0.72f;
    public static final float CROSS_HALF_THICK_16 = CROSS_THICK_16 * 0.5f;

    /**
     * 4-quad crop extruded thickness in Minecraft 1/16 block units (~0.040 blocks = 4.0cm).
     */
    public static final float CROP_THICK_16 = 0.64f;
    public static final float CROP_HALF_THICK_16 = CROP_THICK_16 * 0.5f;

    /**
     * Hollow tree leaf inward wall thickness in Minecraft 1/16 block units (2/16 = 0.125 blocks).
     */
    public static final float LEAF_WALL_THICK_16 = 2.0f;
    public static final float LEAF_WALL_THICK_UNIT = LEAF_WALL_THICK_16 / 16.0f;

    private static final int PLANT_ALPHA_THRESHOLD = 112;
    private static final int LEAF_ALPHA_THRESHOLD = 148;

    private static final ConcurrentHashMap<String, CachedMaskMesh> PLANT_MASK_CACHE = new ConcurrentHashMap<>(256);
    private static final ConcurrentHashMap<String, CachedMaskMesh> LEAF_MASK_CACHE = new ConcurrentHashMap<>(64);
    private Foliage3DMeshBuilder() {
    }    private static final CachedMaskMesh SOLID_1X1_MESH = buildCachedMaskMesh(new boolean[]{true}, 1, 1);

    /**
     * Normalizes a Minecraft texture key (e.g. {@code "minecraft:block/oak_leaves"} &rarr; {@code "oak_leaves"}).
     */
    public static String normalizeBlockTextureKey(String rawKey) {
        if (rawKey == null || rawKey.isEmpty()) return "";
        String s = rawKey.toLowerCase(Locale.ROOT);
        int colon = s.indexOf(':');
        if (colon >= 0) {
            s = s.substring(colon + 1);
        }
        if (s.startsWith("block/")) {
            s = s.substring("block/".length());
        } else if (s.startsWith("blocks/")) {
            s = s.substring("blocks/".length());
        }
        if (s.endsWith(".png")) {
            s = s.substring(0, s.length() - 4);
        }
        return s;
    }

    /**
     * Loads and caches a compact silhouette extrusion mesh for cross/crop plants (32x32 max, O(1) after first load).
     */
    public static CachedMaskMesh getOrLoadPlantMaskMesh(String blockTextureKey) {
        String clean = normalizeBlockTextureKey(blockTextureKey);
        if (clean.isEmpty() || clean.contains("..")) {
            return SOLID_1X1_MESH;
        }
        return PLANT_MASK_CACHE.computeIfAbsent(clean, key -> {
            // Mip 5 = 32x32 on 1K KTX2 -> crisp botanical silhouettes with compact ~35-80 greedy quads per plane
            Ktx2TextureLoader.AlphaMaskGrid grid = loadBlockKtx2Mask(key, 5, PLANT_ALPHA_THRESHOLD);
            if (grid == null) {
                grid = loadBlockKtx2Mask(key, 6, PLANT_ALPHA_THRESHOLD);
            }
            if (grid == null) {
                return SOLID_1X1_MESH;
            }
            return buildCachedMaskMesh(grid.solid(), grid.width(), grid.height());
        });
    }

    /**
     * Loads and caches a compact silhouette extrusion mesh for hollow tree leaf walls (16x16 preferred,
     * stepping up to 32x32 if 16x16 averaged out small leaf gaps).
     */
    public static CachedMaskMesh getOrLoadLeafMaskMesh(String blockTextureKey) {
        String clean = normalizeBlockTextureKey(blockTextureKey);
        if (clean.isEmpty() || clean.contains("..")) {
            return SOLID_1X1_MESH;
        }
        return LEAF_MASK_CACHE.computeIfAbsent(clean, key -> {
            Ktx2TextureLoader.AlphaMaskGrid grid16 = loadBlockKtx2Mask(key, 6, LEAF_ALPHA_THRESHOLD);
            if (grid16 != null) {
                int holes = countHoles(grid16.solid());
                int total = grid16.solid().length;
                if (holes * 40 >= total) { // >= 2.5% transparent cutout holes preserved at 16x16
                    return buildCachedMaskMesh(grid16.solid(), grid16.width(), grid16.height());
                }
            }
            Ktx2TextureLoader.AlphaMaskGrid grid32 = loadBlockKtx2Mask(key, 5, LEAF_ALPHA_THRESHOLD);
            if (grid32 != null) {
                return buildCachedMaskMesh(grid32.solid(), grid32.width(), grid32.height());
            }
            if (grid16 != null) {
                return buildCachedMaskMesh(grid16.solid(), grid16.width(), grid16.height());
            }
            return SOLID_1X1_MESH;
        });
    }

    private static int countHoles(boolean[] solid) {
        int holes = 0;
        for (boolean s : solid) {
            if (!s) holes++;
        }
        return holes;
    }

    private static Ktx2TextureLoader.AlphaMaskGrid loadBlockKtx2Mask(String cleanName, int targetMip, int alphaThreshold) {
        List<String> candidates = new ArrayList<>(6);
        candidates.add("assets/jing_zero/textures/block/" + cleanName + "/" + cleanName + "_diffuseOriginal.ktx2");
        candidates.add("assets/jing_zero/textures/block/" + cleanName + "/" + cleanName + "_diffuse.ktx2");
        // Handle grouped double-plant / crop folders (e.g. tall_grass/tall_grass_bottom_diffuseOriginal.ktx2)
        String parentFolder = null;
        if (cleanName.endsWith("_top")) {
            parentFolder = cleanName.substring(0, cleanName.length() - "_top".length());
        } else if (cleanName.endsWith("_bottom")) {
            parentFolder = cleanName.substring(0, cleanName.length() - "_bottom".length());
        } else {
            int stageIdx = cleanName.lastIndexOf("_stage");
            if (stageIdx > 0) {
                parentFolder = cleanName.substring(0, stageIdx);
            }
        }
        if (parentFolder != null && !parentFolder.isEmpty()) {
            candidates.add("assets/jing_zero/textures/block/" + parentFolder + "/" + cleanName + "_diffuseOriginal.ktx2");
            candidates.add("assets/jing_zero/textures/block/" + parentFolder + "/" + cleanName + "_diffuse.ktx2");
            candidates.add("assets/jing_zero/textures/block/" + parentFolder + "/" + parentFolder + "_diffuseOriginal.ktx2");
        }
        for (String rel : candidates) {
            byte[] bytes = readResourceBytes(rel);
            if (bytes != null) {
                try {
                    Ktx2TextureLoader.AlphaMaskGrid g =
                            Ktx2TextureLoader.decodeSolidAlphaMaskAtMip(bytes, targetMip, alphaThreshold);
                    if (g != null && g.width() > 0 && g.height() > 0) {
                        return g;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private static byte[] readResourceBytes(String relPath) {
        try (InputStream is = Foliage3DMeshBuilder.class.getResourceAsStream("/" + relPath)) {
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
     * Compiles any binary alpha mask {@code rawSolid[gw * gh]} into greedy solid rects and
     * boundary edge spans (reusing {@link Item2DMeshExtractor}'s watertight greedy decomposition).
     */
    public static CachedMaskMesh buildCachedMaskMesh(boolean[] rawSolid, int gw, int gh) {
        if (rawSolid == null || gw <= 0 || gh <= 0) {
            return SOLID_1X1_MESH;
        }
        boolean[] solid = Item2DMeshExtractor.cleanMask(rawSolid, gw, gh);
        List<int[]> rects = Item2DMeshExtractor.computeGreedySolidRects(solid, gw, gh);
        if (rects.isEmpty()) {
            return SOLID_1X1_MESH;
        }
        boolean hasHoles = countHoles(solid) > 0;

        List<int[]> hSpans = new ArrayList<>(gw * 2);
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

        List<int[]> vSpans = new ArrayList<>(gh * 2);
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

        return new CachedMaskMesh(gw, gh, hasHoles, List.copyOf(rects), List.copyOf(hSpans), List.copyOf(vSpans));
    }

    /**
     * Builds thickened 3D {@link BlockElement}s for Minecraft's {@code block/cross} &amp; {@code block/tinted_cross}
     * models (two &plusmn;45&deg; rotated planes extruded to {@value #CROSS_THICK_16}/16 block thickness).
     */
    public static List<BlockElement> buildThickCrossBlockElements(
            String textureRef, String resolvedTextureKey, int tintIndex) {
        CachedMaskMesh mesh = getOrLoadPlantMaskMesh(resolvedTextureKey);
        List<BlockElement> out = Lists.newArrayListWithCapacity(
                (mesh.rects.size() + mesh.hSpans.size() + mesh.vSpans.size()) * 2);

        BlockElementRotation rot45 = new BlockElementRotation(
                new Vector3f(8.0f, 8.0f, 8.0f), Direction.Axis.Y, 45.0f, true);

        // Plane A: XY slab centered at z = 8 (spans x in [0.8..15.2], y in [0..16], z in [8-half..8+half])
        appendVerticalSlabZElements(out, mesh, textureRef, tintIndex,
                0.8f, 15.2f, 0.0f, 16.0f,
                8.0f - CROSS_HALF_THICK_16, 8.0f + CROSS_HALF_THICK_16, rot45, false);

        // Plane B: ZY slab centered at x = 8 (spans z in [0.8..15.2], y in [0..16], x in [8-half..8+half])
        appendVerticalSlabXElements(out, mesh, textureRef, tintIndex,
                0.8f, 15.2f, 0.0f, 16.0f,
                8.0f - CROSS_HALF_THICK_16, 8.0f + CROSS_HALF_THICK_16, rot45, false);

        return out;
    }

    /**
     * Builds thickened 3D {@link BlockElement}s for Minecraft's 4-quad {@code block/crop} model
     * (4 vertical planes at z = 4, z = 12, x = 4, x = 12 extruded to {@value #CROP_THICK_16}/16 thickness).
     */
    public static List<BlockElement> buildThickCropBlockElements(
            String textureRef, String resolvedTextureKey, int tintIndex) {
        CachedMaskMesh mesh = getOrLoadPlantMaskMesh(resolvedTextureKey);
        List<BlockElement> out = Lists.newArrayListWithCapacity(
                (mesh.rects.size() + mesh.hSpans.size() + mesh.vSpans.size()) * 4);

        // 4 parallel crop planes matching vanilla block/crop.json (y in [-1..15] to sit flush on farmland)
        appendVerticalSlabZElements(out, mesh, textureRef, tintIndex,
                0.0f, 16.0f, -1.0f, 15.0f,
                4.0f - CROP_HALF_THICK_16, 4.0f + CROP_HALF_THICK_16, null, false);
        appendVerticalSlabZElements(out, mesh, textureRef, tintIndex,
                0.0f, 16.0f, -1.0f, 15.0f,
                12.0f - CROP_HALF_THICK_16, 12.0f + CROP_HALF_THICK_16, null, false);
        appendVerticalSlabXElements(out, mesh, textureRef, tintIndex,
                0.0f, 16.0f, -1.0f, 15.0f,
                4.0f - CROP_HALF_THICK_16, 4.0f + CROP_HALF_THICK_16, null, false);
        appendVerticalSlabXElements(out, mesh, textureRef, tintIndex,
                0.0f, 16.0f, -1.0f, 15.0f,
                12.0f - CROP_HALF_THICK_16, 12.0f + CROP_HALF_THICK_16, null, false);

        return out;
    }

    /**
     * Builds hollow thick-walled 3D {@link BlockElement}s for Minecraft's {@code block/leaves} model:
     * a full 16&times;16&times;16 outer cube with a hollow 12&times;12&times;12 interior and 2/16-thick
     * inward-extruded leafy walls + cutout rim edges on all 6 faces.
     */
    public static List<BlockElement> buildHollowThickLeavesBlockElements(
            String textureRef, String resolvedTextureKey, int tintIndex) {
        CachedMaskMesh mesh = getOrLoadLeafMaskMesh(resolvedTextureKey);
        List<BlockElement> out = Lists.newArrayListWithCapacity(
                (mesh.rects.size() + mesh.hSpans.size() + mesh.vSpans.size()) * 6);

        final float T = LEAF_WALL_THICK_16; // 2.0 / 16 inward thickness
        // Slight inset on inner faces prevents Z-fighting at the 12 internal box corners
        final float eps = 0.02f;

        // 1. UP face shell: y in [16-T, 16] (outer UP at 16, inner DOWN at 16-T, inward cutout side walls)
        appendHorizontalLeafShellElements(out, mesh, textureRef, tintIndex,
                Direction.UP, Direction.DOWN, 16.0f - T, 16.0f, eps);

        // 2. DOWN face shell: y in [0, T] (outer DOWN at 0, inner UP at T, inward cutout side walls)
        appendHorizontalLeafShellElements(out, mesh, textureRef, tintIndex,
                Direction.DOWN, Direction.UP, 0.0f, T, eps);

        // 3. SOUTH face shell: z in [16-T, 16]
        appendVerticalLeafShellZElements(out, mesh, textureRef, tintIndex,
                Direction.SOUTH, Direction.NORTH, 16.0f - T, 16.0f, eps);

        // 4. NORTH face shell: z in [0, T]
        appendVerticalLeafShellZElements(out, mesh, textureRef, tintIndex,
                Direction.NORTH, Direction.SOUTH, 0.0f, T, eps);

        // 5. EAST face shell: x in [16-T, 16]
        appendVerticalLeafShellXElements(out, mesh, textureRef, tintIndex,
                Direction.EAST, Direction.WEST, 16.0f - T, 16.0f, eps);

        // 6. WEST face shell: x in [0, T]
        appendVerticalLeafShellXElements(out, mesh, textureRef, tintIndex,
                Direction.WEST, Direction.EAST, 0.0f, T, eps);

        return out;
    }

    // =========================================================================
    // 1. MINECRAFT BlockElement BUILDERS (Used by BlockModelFoliage3DMixin)
    // =========================================================================

    private static void appendVerticalSlabZElements(
            List<BlockElement> out, CachedMaskMesh mesh, String texRef, int tintIndex,
            float xMin, float xMax, float yMin, float yMax,
            float zMin, float zMax, BlockElementRotation rot, boolean shade) {
        float xSpan = xMax - xMin;
        float ySpan = yMax - yMin;
        float cellU = 16.0f / mesh.gw;
        float cellV = 16.0f / mesh.gh;
        float insetU = cellU * 0.08f;
        float insetV = cellV * 0.08f;

        // Front (+Z) & Back (-Z) greedy solid rects
        for (int[] r : mesh.rects) {
            float fx0 = xMin + (r[0] / (float) mesh.gw) * xSpan;
            float fx1 = xMin + (r[2] / (float) mesh.gw) * xSpan;
            float fyTop = yMax - (r[1] / (float) mesh.gh) * ySpan;
            float fyBot = yMax - (r[3] / (float) mesh.gh) * ySpan;

            float u0 = r[0] * cellU + insetU;
            float u1 = r[2] * cellU - insetU;
            if (u1 < u0) u0 = u1 = 0.5f * (r[0] + r[2]) * cellU;
            float v0 = r[1] * cellV + insetV;
            float v1 = r[3] * cellV - insetV;
            if (v1 < v0) v0 = v1 = 0.5f * (r[1] + r[3]) * cellV;

            Map<Direction, BlockElementFace> fb = Maps.newHashMap();
            fb.put(Direction.SOUTH, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{u0, v0, u1, v1}, 0)));
            fb.put(Direction.NORTH, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{u1, v0, u0, v1}, 0)));
            out.add(new BlockElement(new Vector3f(fx0, fyBot, zMin), new Vector3f(fx1, fyTop, zMax), fb, rot, shade));
        }

        // Extruded horizontal boundary walls (UP / DOWN)
        for (int[] hs : mesh.hSpans) {
            Direction dir = (hs[0] > 0) ? Direction.UP : Direction.DOWN;
            float fx0 = xMin + (hs[1] / (float) mesh.gw) * xSpan;
            float fx1 = xMin + (hs[2] / (float) mesh.gw) * xSpan;
            int gy = hs[3];
            float fy = (dir == Direction.UP)
                    ? (yMax - (gy / (float) mesh.gh) * ySpan)
                    : (yMax - ((gy + 1) / (float) mesh.gh) * ySpan);
            float u0 = hs[1] * cellU + insetU;
            float u1 = hs[2] * cellU - insetU;
            if (u1 < u0) u0 = u1 = 0.5f * (hs[1] + hs[2]) * cellU;
            float vMid = (gy + 0.5f) * cellV;

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(dir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{u0, vMid, u1, vMid}, 0)));
            out.add(new BlockElement(new Vector3f(fx0, fy, zMin), new Vector3f(fx1, fy, zMax), f, rot, shade));
        }

        // Extruded vertical boundary walls (WEST / EAST)
        for (int[] vs : mesh.vSpans) {
            Direction dir = (vs[0] > 0) ? Direction.EAST : Direction.WEST;
            int gx = vs[1];
            float fx = (dir == Direction.EAST)
                    ? (xMin + ((gx + 1) / (float) mesh.gw) * xSpan)
                    : (xMin + (gx / (float) mesh.gw) * xSpan);
            float fyTop = yMax - (vs[2] / (float) mesh.gh) * ySpan;
            float fyBot = yMax - (vs[3] / (float) mesh.gh) * ySpan;
            float uMid = (gx + 0.5f) * cellU;
            float v0 = vs[2] * cellV + insetV;
            float v1 = vs[3] * cellV - insetV;
            if (v1 < v0) v0 = v1 = 0.5f * (vs[2] + vs[3]) * cellV;

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(dir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{uMid, v0, uMid, v1}, 0)));
            out.add(new BlockElement(new Vector3f(fx, fyBot, zMin), new Vector3f(fx, fyTop, zMax), f, rot, shade));
        }
    }

    private static void appendVerticalSlabXElements(
            List<BlockElement> out, CachedMaskMesh mesh, String texRef, int tintIndex,
            float zMin, float zMax, float yMin, float yMax,
            float xMin, float xMax, BlockElementRotation rot, boolean shade) {
        float zSpan = zMax - zMin;
        float ySpan = yMax - yMin;
        float cellU = 16.0f / mesh.gw;
        float cellV = 16.0f / mesh.gh;
        float insetU = cellU * 0.08f;
        float insetV = cellV * 0.08f;

        // Front (+X) & Back (-X) greedy solid rects
        for (int[] r : mesh.rects) {
            float fz0 = zMin + (r[0] / (float) mesh.gw) * zSpan;
            float fz1 = zMin + (r[2] / (float) mesh.gw) * zSpan;
            float fyTop = yMax - (r[1] / (float) mesh.gh) * ySpan;
            float fyBot = yMax - (r[3] / (float) mesh.gh) * ySpan;

            float u0 = r[0] * cellU + insetU;
            float u1 = r[2] * cellU - insetU;
            if (u1 < u0) u0 = u1 = 0.5f * (r[0] + r[2]) * cellU;
            float v0 = r[1] * cellV + insetV;
            float v1 = r[3] * cellV - insetV;
            if (v1 < v0) v0 = v1 = 0.5f * (r[1] + r[3]) * cellV;

            Map<Direction, BlockElementFace> fb = Maps.newHashMap();
            fb.put(Direction.WEST, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{u0, v0, u1, v1}, 0)));
            fb.put(Direction.EAST, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{u1, v0, u0, v1}, 0)));
            out.add(new BlockElement(new Vector3f(xMin, fyBot, fz0), new Vector3f(xMax, fyTop, fz1), fb, rot, shade));
        }

        // Extruded horizontal boundary walls (UP / DOWN):
        // FaceBakery maps U->X (thin thickness) and V->Z (long leaf span), so rotate UV 90(UP)/270(DOWN)
        // to map u0..u1 cleanly along Z and constant vMid across X!
        for (int[] hs : mesh.hSpans) {
            Direction dir = (hs[0] > 0) ? Direction.UP : Direction.DOWN;
            float fz0 = zMin + (hs[1] / (float) mesh.gw) * zSpan;
            float fz1 = zMin + (hs[2] / (float) mesh.gw) * zSpan;
            int gy = hs[3];
            float fy = (dir == Direction.UP)
                    ? (yMax - (gy / (float) mesh.gh) * ySpan)
                    : (yMax - ((gy + 1) / (float) mesh.gh) * ySpan);
            float u0 = hs[1] * cellU + insetU;
            float u1 = hs[2] * cellU - insetU;
            if (u1 < u0) u0 = u1 = 0.5f * (hs[1] + hs[2]) * cellU;
            float vMid = (gy + 0.5f) * cellV;
            int uvRot = (dir == Direction.UP) ? 90 : 270;

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(dir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{u0, vMid, u1, vMid}, uvRot)));
            out.add(new BlockElement(new Vector3f(xMin, fy, fz0), new Vector3f(xMax, fy, fz1), f, rot, shade));
        }

        // Extruded vertical boundary walls (NORTH / SOUTH)
        for (int[] vs : mesh.vSpans) {
            Direction dir = (vs[0] > 0) ? Direction.SOUTH : Direction.NORTH;
            int gx = vs[1];
            float fz = (dir == Direction.SOUTH)
                    ? (zMin + ((gx + 1) / (float) mesh.gw) * zSpan)
                    : (zMin + (gx / (float) mesh.gw) * zSpan);
            float fyTop = yMax - (vs[2] / (float) mesh.gh) * ySpan;
            float fyBot = yMax - (vs[3] / (float) mesh.gh) * ySpan;
            float uMid = (gx + 0.5f) * cellU;
            float v0 = vs[2] * cellV + insetV;
            float v1 = vs[3] * cellV - insetV;
            if (v1 < v0) v0 = v1 = 0.5f * (vs[2] + vs[3]) * cellV;

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(dir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{uMid, v0, uMid, v1}, 0)));
            out.add(new BlockElement(new Vector3f(xMin, fyBot, fz), new Vector3f(xMax, fyTop, fz), f, rot, shade));
        }
    }

    private static void appendHorizontalLeafShellElements(
            List<BlockElement> out, CachedMaskMesh mesh, String texRef, int tintIndex,
            Direction outerDir, Direction innerDir, float yMin, float yMax, float eps) {
        final float T = LEAF_WALL_THICK_16;
        final float innerMin = T;
        final float innerMax = 16.0f - T;

        // 1. Full 16x16 outer cube face (1K alpha-cutout preserves exact leaf silhouette, cullface = outerDir)
        Map<Direction, BlockElementFace> outerFaces = Maps.newHashMap();
        outerFaces.put(outerDir, new BlockElementFace(outerDir, tintIndex, texRef,
                new BlockFaceUV(new float[]{0.0f, 0.0f, 16.0f, 16.0f}, 0)));
        float outerY = (outerDir == Direction.UP) ? yMax : yMin;
        out.add(new BlockElement(
                new Vector3f(0.0f, outerY, 0.0f),
                new Vector3f(16.0f, outerY, 16.0f),
                outerFaces, null, true));

        // 2. Hollow interior cavity wall [2..14]x[2..14] shifted inward by 2/16 (zero corner Z-fighting!)
        Map<Direction, BlockElementFace> innerFaces = Maps.newHashMap();
        innerFaces.put(innerDir, new BlockElementFace(null, tintIndex, texRef,
                new BlockFaceUV(new float[]{innerMin, innerMax, innerMax, innerMin}, 0)));
        float innerY = (outerDir == Direction.UP) ? yMin : yMax;
        out.add(new BlockElement(
                new Vector3f(innerMin, innerY, innerMin),
                new Vector3f(innerMax, innerY, innerMax),
                innerFaces, null, true));

        // 3. Inward cutout rim walls along interior transparent gaps inside [2..14]
        float cellU = 16.0f / mesh.gw;
        float cellV = 16.0f / mesh.gh;
        float insetU = cellU * 0.08f;
        float insetV = cellV * 0.08f;

        for (int[] hs : mesh.hSpans) {
            boolean isNorthEdge = (hs[0] > 0);
            int gy = hs[3];
            if (isNorthEdge && gy == 0) continue;
            if (!isNorthEdge && gy == mesh.gh - 1) continue;
            float fz = isNorthEdge ? (gy * cellV) : ((gy + 1) * cellV);
            if (fz <= innerMin + 0.05f || fz >= innerMax - 0.05f) continue;
            float x0 = Math.max(innerMin, hs[1] * cellU);
            float x1 = Math.min(innerMax, hs[2] * cellU);
            if (x1 - x0 < 0.05f) continue;
            Direction rimDir = isNorthEdge ? Direction.NORTH : Direction.SOUTH;
            float u0 = x0 + insetU;
            float u1 = x1 - insetU;
            if (u1 < u0) u0 = u1 = 0.5f * (x0 + x1);
            float vMid = (gy + 0.5f) * cellV;

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(rimDir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{u0, vMid, u1, vMid}, 0)));
            out.add(new BlockElement(new Vector3f(x0, yMin + eps, fz), new Vector3f(x1, yMax - eps, fz), f, null, true));
        }

        for (int[] vs : mesh.vSpans) {
            boolean isEastEdge = (vs[0] > 0);
            int gx = vs[1];
            if (!isEastEdge && gx == 0) continue;
            if (isEastEdge && gx == mesh.gw - 1) continue;
            float fx = isEastEdge ? ((gx + 1) * cellU) : (gx * cellU);
            if (fx <= innerMin + 0.05f || fx >= innerMax - 0.05f) continue;
            float z0 = Math.max(innerMin, vs[2] * cellV);
            float z1 = Math.min(innerMax, vs[3] * cellV);
            if (z1 - z0 < 0.05f) continue;
            Direction rimDir = isEastEdge ? Direction.EAST : Direction.WEST;
            float uMid = (gx + 0.5f) * cellU;
            float v0 = z0 + insetV;
            float v1 = z1 - insetV;
            if (v1 < v0) v0 = v1 = 0.5f * (z0 + z1);
            // FaceBakery maps U->Z and V->Y on EAST/WEST; rotate 90(EAST)/270(WEST) so v0..v1 runs along Z and uMid is constant along Y!
            int uvRot = isEastEdge ? 90 : 270;

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(rimDir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{uMid, v0, uMid, v1}, uvRot)));
            out.add(new BlockElement(new Vector3f(fx, yMin + eps, z0), new Vector3f(fx, yMax - eps, z1), f, null, true));
        }
    }

    private static void appendVerticalLeafShellZElements(
            List<BlockElement> out, CachedMaskMesh mesh, String texRef, int tintIndex,
            Direction outerDir, Direction innerDir, float zMin, float zMax, float eps) {
        final float T = LEAF_WALL_THICK_16;
        final float innerMin = T;
        final float innerMax = 16.0f - T;

        // 1. Full 16x16 outer cube face
        Map<Direction, BlockElementFace> outerFaces = Maps.newHashMap();
        outerFaces.put(outerDir, new BlockElementFace(outerDir, tintIndex, texRef,
                new BlockFaceUV(new float[]{0.0f, 0.0f, 16.0f, 16.0f}, 0)));
        float outerZ = (outerDir == Direction.SOUTH) ? zMax : zMin;
        out.add(new BlockElement(
                new Vector3f(0.0f, 0.0f, outerZ),
                new Vector3f(16.0f, 16.0f, outerZ),
                outerFaces, null, true));

        // 2. Hollow interior cavity wall [2..14]x[2..14] shifted inward by 2/16
        Map<Direction, BlockElementFace> innerFaces = Maps.newHashMap();
        innerFaces.put(innerDir, new BlockElementFace(null, tintIndex, texRef,
                new BlockFaceUV(new float[]{innerMax, innerMin, innerMin, innerMax}, 0)));
        float innerZ = (outerDir == Direction.SOUTH) ? zMin : zMax;
        out.add(new BlockElement(
                new Vector3f(innerMin, innerMin, innerZ),
                new Vector3f(innerMax, innerMax, innerZ),
                innerFaces, null, true));

        // 3. Inward cutout rim walls along interior transparent gaps inside [2..14]
        float cellU = 16.0f / mesh.gw;
        float cellV = 16.0f / mesh.gh;
        float insetU = cellU * 0.08f;
        float insetV = cellV * 0.08f;

        for (int[] hs : mesh.hSpans) {
            boolean isUp = (hs[0] > 0);
            int gy = hs[3];
            if (isUp && gy == 0) continue;
            if (!isUp && gy == mesh.gh - 1) continue;
            float fy = isUp ? (16.0f - gy * cellV) : (16.0f - (gy + 1) * cellV);
            if (fy <= innerMin + 0.05f || fy >= innerMax - 0.05f) continue;
            float x0 = Math.max(innerMin, hs[1] * cellU);
            float x1 = Math.min(innerMax, hs[2] * cellU);
            if (x1 - x0 < 0.05f) continue;
            Direction rimDir = isUp ? Direction.UP : Direction.DOWN;
            float u0 = x0 + insetU;
            float u1 = x1 - insetU;
            if (u1 < u0) u0 = u1 = 0.5f * (x0 + x1);
            float vMid = (gy + 0.5f) * cellV;

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(rimDir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{u0, vMid, u1, vMid}, 0)));
            out.add(new BlockElement(new Vector3f(x0, fy, zMin + eps), new Vector3f(x1, fy, zMax - eps), f, null, true));
        }

        for (int[] vs : mesh.vSpans) {
            boolean isEast = (vs[0] > 0);
            int gx = vs[1];
            if (!isEast && gx == 0) continue;
            if (isEast && gx == mesh.gw - 1) continue;
            float fx = isEast ? ((gx + 1) * cellU) : (gx * cellU);
            if (fx <= innerMin + 0.05f || fx >= innerMax - 0.05f) continue;
            float yTop = Math.min(innerMax, 16.0f - vs[2] * cellV);
            float yBot = Math.max(innerMin, 16.0f - vs[3] * cellV);
            if (yTop - yBot < 0.05f) continue;
            Direction rimDir = isEast ? Direction.EAST : Direction.WEST;
            float uMid = (gx + 0.5f) * cellU;
            float v0 = (16.0f - yTop) + insetV;
            float v1 = (16.0f - yBot) - insetV;
            if (v1 < v0) v0 = v1 = 0.5f * ((16.0f - yTop) + (16.0f - yBot));

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(rimDir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{uMid, v0, uMid, v1}, 0)));
            out.add(new BlockElement(new Vector3f(fx, yBot, zMin + eps), new Vector3f(fx, yTop, zMax - eps), f, null, true));
        }
    }

    private static void appendVerticalLeafShellXElements(
            List<BlockElement> out, CachedMaskMesh mesh, String texRef, int tintIndex,
            Direction outerDir, Direction innerDir, float xMin, float xMax, float eps) {
        final float T = LEAF_WALL_THICK_16;
        final float innerMin = T;
        final float innerMax = 16.0f - T;

        // 1. Full 16x16 outer cube face
        Map<Direction, BlockElementFace> outerFaces = Maps.newHashMap();
        outerFaces.put(outerDir, new BlockElementFace(outerDir, tintIndex, texRef,
                new BlockFaceUV(new float[]{0.0f, 0.0f, 16.0f, 16.0f}, 0)));
        float outerX = (outerDir == Direction.EAST) ? xMax : xMin;
        out.add(new BlockElement(
                new Vector3f(outerX, 0.0f, 0.0f),
                new Vector3f(outerX, 16.0f, 16.0f),
                outerFaces, null, true));

        // 2. Hollow interior cavity wall [2..14]x[2..14] shifted inward by 2/16
        Map<Direction, BlockElementFace> innerFaces = Maps.newHashMap();
        innerFaces.put(innerDir, new BlockElementFace(null, tintIndex, texRef,
                new BlockFaceUV(new float[]{innerMax, innerMin, innerMin, innerMax}, 0)));
        float innerX = (outerDir == Direction.EAST) ? xMin : xMax;
        out.add(new BlockElement(
                new Vector3f(innerX, innerMin, innerMin),
                new Vector3f(innerX, innerMax, innerMax),
                innerFaces, null, true));

        // 3. Inward cutout rim walls along interior transparent gaps inside [2..14]
        float cellU = 16.0f / mesh.gw;
        float cellV = 16.0f / mesh.gh;
        float insetU = cellU * 0.08f;
        float insetV = cellV * 0.08f;

        for (int[] hs : mesh.hSpans) {
            boolean isUp = (hs[0] > 0);
            int gy = hs[3];
            if (isUp && gy == 0) continue;
            if (!isUp && gy == mesh.gh - 1) continue;
            float fy = isUp ? (16.0f - gy * cellV) : (16.0f - (gy + 1) * cellV);
            if (fy <= innerMin + 0.05f || fy >= innerMax - 0.05f) continue;
            float z0 = Math.max(innerMin, hs[1] * cellU);
            float z1 = Math.min(innerMax, hs[2] * cellU);
            if (z1 - z0 < 0.05f) continue;
            Direction rimDir = isUp ? Direction.UP : Direction.DOWN;
            float u0 = z0 + insetU;
            float u1 = z1 - insetU;
            if (u1 < u0) u0 = u1 = 0.5f * (z0 + z1);
            float vMid = (gy + 0.5f) * cellV;
            // FaceBakery maps U->X (wall thickness) and V->Z (rim length) on UP/DOWN; rotate 90(UP)/270(DOWN)!
            int uvRot = isUp ? 90 : 270;

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(rimDir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{u0, vMid, u1, vMid}, uvRot)));
            out.add(new BlockElement(new Vector3f(xMin + eps, fy, z0), new Vector3f(xMax - eps, fy, z1), f, null, true));
        }

        for (int[] vs : mesh.vSpans) {
            boolean isSouth = (vs[0] > 0);
            int gx = vs[1];
            if (!isSouth && gx == 0) continue;
            if (isSouth && gx == mesh.gw - 1) continue;
            float fz = isSouth ? ((gx + 1) * cellU) : (gx * cellU);
            if (fz <= innerMin + 0.05f || fz >= innerMax - 0.05f) continue;
            float yTop = Math.min(innerMax, 16.0f - vs[2] * cellV);
            float yBot = Math.max(innerMin, 16.0f - vs[3] * cellV);
            if (yTop - yBot < 0.05f) continue;
            Direction rimDir = isSouth ? Direction.SOUTH : Direction.NORTH;
            float uMid = (gx + 0.5f) * cellU;
            float v0 = (16.0f - yTop) + insetV;
            float v1 = (16.0f - yBot) - insetV;
            if (v1 < v0) v0 = v1 = 0.5f * ((16.0f - yTop) + (16.0f - yBot));

            Map<Direction, BlockElementFace> f = Maps.newHashMap();
            f.put(rimDir, new BlockElementFace(null, tintIndex, texRef, new BlockFaceUV(new float[]{uMid, v0, uMid, v1}, 0)));
            out.add(new BlockElement(new Vector3f(xMin + eps, yBot, fz), new Vector3f(xMax - eps, yTop, fz), f, null, true));
        }
    }

    /**
     * Emits a 3D thickened Cross plant (2 diagonal &plusmn;45&deg; extruded slabs with front, back &amp; side walls)
     * in chunk-local coordinates {@code [bx..bx+1, by..by+1, bz..bz+1]}.
     */
    public static void emitThickCrossQuads(
            String blockTextureKey,
            float bx, float by, float bz,
            float[] suv,
            QuadEmitter out) {
        CachedMaskMesh mesh = getOrLoadPlantMaskMesh(blockTextureKey);
        final float halfThick = CROSS_HALF_THICK_16 / 16.0f; // 0.0225f
        final float invSqrt2 = 0.70710677f;
        final float diagSpan = 0.70f * 1.41421356f; // ~0.99m diagonal width across [0.15..0.85]
        final float height = 0.96f;

        // Plane 1: origin (bx+0.15, by, bz+0.15), U-axis = (+invSqrt2, 0, +invSqrt2), V-axis = (0, 1, 0), N = U x V = (-invSqrt2, 0, +invSqrt2)
        emitExtrudedOrientedSlab(mesh, suv, out,
                bx + 0.15f, by, bz + 0.15f,
                invSqrt2 * diagSpan, 0f, invSqrt2 * diagSpan,
                0f, height, 0f,
                -invSqrt2, 0f, invSqrt2,
                -halfThick, halfThick, true);

        // Plane 2: origin (bx+0.85, by, bz+0.15), U-axis = (-invSqrt2, 0, +invSqrt2), V-axis = (0, 1, 0), N = U x V = (-invSqrt2, 0, -invSqrt2)
        emitExtrudedOrientedSlab(mesh, suv, out,
                bx + 0.85f, by, bz + 0.15f,
                -invSqrt2 * diagSpan, 0f, invSqrt2 * diagSpan,
                0f, height, 0f,
                -invSqrt2, 0f, -invSqrt2,
                -halfThick, halfThick, true);
    }

    /**
     * Emits a 3D thickened 4-Quad Crop plant (4 parallel extruded slabs at z = 0.25/0.75 &amp; x = 0.25/0.75)
     * in chunk-local coordinates {@code [bx..bx+1, by..by+1, bz..bz+1]}.
     */
    public static void emitThickCropQuads(
            String blockTextureKey,
            float bx, float by, float bz,
            float[] suv,
            QuadEmitter out) {
        CachedMaskMesh mesh = getOrLoadPlantMaskMesh(blockTextureKey);
        final float halfThick = CROP_HALF_THICK_16 / 16.0f; // 0.020f
        final float height = 0.9375f;

        // Z = 0.25 and Z = 0.75
        emitExtrudedOrientedSlab(mesh, suv, out,
                bx, by, bz + 0.25f,
                1f, 0f, 0f,
                0f, height, 0f,
                0f, 0f, 1f,
                -halfThick, halfThick, true);
        emitExtrudedOrientedSlab(mesh, suv, out,
                bx, by, bz + 0.75f,
                1f, 0f, 0f,
                0f, height, 0f,
                0f, 0f, 1f,
                -halfThick, halfThick, true);

        // X = 0.25 and X = 0.75
        emitExtrudedOrientedSlab(mesh, suv, out,
                bx + 0.25f, by, bz + 1f,
                0f, 0f, -1f,
                0f, height, 0f,
                1f, 0f, 0f,
                -halfThick, halfThick, true);
        emitExtrudedOrientedSlab(mesh, suv, out,
                bx + 0.75f, by, bz + 1f,
                0f, 0f, -1f,
                0f, height, 0f,
                1f, 0f, 0f,
                -halfThick, halfThick, true);
    }

    /**
     * Emits one face of a hollow thick-walled Tree Leaf cube (outer face at cube boundary,
     * inner back-face shifted INWARD by {@value #LEAF_WALL_THICK_UNIT}, and inward cutout rim walls
     * around transparent holes in the leaf texture).
     */
    public static void emitHollowThickLeafFace(
            String blockTextureKey,
            Direction faceDir,
            float bx, float by, float bz,
            float[] suv,
            QuadEmitter out) {
        CachedMaskMesh mesh = getOrLoadLeafMaskMesh(blockTextureKey);
        final float T = LEAF_WALL_THICK_UNIT; // 0.125f inward

        // Coordinate convention for emitExtrudedOrientedSlab:
        //   origin = bottom-left corner of outer face when looking AT the outer face (opposite to normal N),
        //   uVec   = left -> right along +U (top-left -> top-right),
        //   vUpVec = bottom -> top along -V (bottom-left -> top-left),
        //   normal = outward unit normal N (dMax = 0 is outer face, dMin = -T is inward cavity face!)
        switch (faceDir) {
            case SOUTH -> emitHollowLeafWallSlab(mesh, suv, out,
                    bx, by, bz + 1f,
                    1f, 0f, 0f,
                    0f, 1f, 0f,
                    0f, 0f, 1f,
                    T);
            case NORTH -> emitHollowLeafWallSlab(mesh, suv, out,
                    bx + 1f, by, bz,
                    -1f, 0f, 0f,
                    0f, 1f, 0f,
                    0f, 0f, -1f,
                    T);
            case EAST -> emitHollowLeafWallSlab(mesh, suv, out,
                    bx + 1f, by, bz + 1f,
                    0f, 0f, -1f,
                    0f, 1f, 0f,
                    1f, 0f, 0f,
                    T);
            case WEST -> emitHollowLeafWallSlab(mesh, suv, out,
                    bx, by, bz,
                    0f, 0f, 1f,
                    0f, 1f, 0f,
                    -1f, 0f, 0f,
                    T);
            case UP -> emitHollowLeafWallSlab(mesh, suv, out,
                    bx, by + 1f, bz + 1f,
                    1f, 0f, 0f,
                    0f, 0f, -1f,
                    0f, 1f, 0f,
                    T);
            case DOWN -> emitHollowLeafWallSlab(mesh, suv, out,
                    bx, by, bz,
                    1f, 0f, 0f,
                    0f, 0f, 1f,
                    0f, -1f, 0f,
                    T);
        }
    }

    // =========================================================================
    // 2. DIRECT RAW QUAD EMITTERS (Used by FullColumnGreedyMesher for HWRT BLAS)
    // =========================================================================

    /**
     * Emits one hollow thick-walled leaf face:
     * <ul>
     *   <li>1 outer 1x1 face at cube boundary ({@code d = 0}, full 1K alpha-cutout in shader),</li>
     *   <li>1 inner hollow-cavity face inset inward by {@code wallT} ({@code [wallT .. 1-wallT]^2} at {@code d = -wallT})
     *       so adjacent inner faces form a watertight {@code 12/16} hollow cube with zero corner Z-fighting,</li>
     *   <li>Inward cutout hole-rim walls connecting {@code d = 0} to {@code d = -wallT} around interior transparent gaps.</li>
     * </ul>
     */
    private static void emitHollowLeafWallSlab(
            CachedMaskMesh mesh, float[] suv, QuadEmitter out,
            float ox, float oy, float oz,
            float ux, float uy, float uz,
            float vx, float vy, float vz,
            float nx, float ny, float nz,
            float wallT) {
        final float uMin = suv[0], vMin = suv[1], uSpan = suv[2] - suv[0], vSpan = suv[3] - suv[1];
        final float invW = 1.0f / mesh.gw;
        final float invH = 1.0f / mesh.gh;
        final float insetU = invW * 0.08f;
        final float insetV = invH * 0.08f;
        final float iMin = wallT;
        final float iMax = 1.0f - wallT;
        final float dMin = -wallT;
        final float dMax = 0.0f;

        // 1. Outer 1x1 face (+N at d = 0): TL(0,1), TR(1,1), BR(1,0), BL(0,0)
        out.emitQuad(
                ox + vx, oy + vy, oz + vz, uMin, vMin,
                ox + ux + vx, oy + uy + vy, oz + uz + vz, uMin + uSpan, vMin,
                ox + ux, oy + uy, oz + uz, uMin + uSpan, vMin + vSpan,
                ox, oy, oz, uMin, vMin + vSpan,
                nx, ny, nz);

        // 2. Inner hollow cavity wall (-N at d = -wallT) over [wallT..1-wallT]^2
        float iu0 = uMin + iMin * uSpan;
        float iu1 = uMin + iMax * uSpan;
        float ivTop = vMin + iMin * vSpan;
        float ivBot = vMin + iMax * vSpan;
        out.emitQuad(
                ox + ux * iMax + vx * iMax + nx * dMin, oy + uy * iMax + vy * iMax + ny * dMin, oz + uz * iMax + vz * iMax + nz * dMin, iu1, ivTop,
                ox + ux * iMin + vx * iMax + nx * dMin, oy + uy * iMin + vy * iMax + ny * dMin, oz + uz * iMin + vz * iMax + nz * dMin, iu0, ivTop,
                ox + ux * iMin + vx * iMin + nx * dMin, oy + uy * iMin + vy * iMin + ny * dMin, oz + uz * iMin + vz * iMin + nz * dMin, iu0, ivBot,
                ox + ux * iMax + vx * iMin + nx * dMin, oy + uy * iMax + vy * iMin + ny * dMin, oz + uz * iMax + vz * iMin + nz * dMin, iu1, ivBot,
                -nx, -ny, -nz);

        if (!mesh.hasCutoutHoles) {
            return;
        }

        // 3. Inward cutout rim walls around interior transparent leaf holes (clamped to [iMin..iMax])
        float uLen = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
        float unx = ux / Math.max(uLen, 1e-5f), uny = uy / Math.max(uLen, 1e-5f), unz = uz / Math.max(uLen, 1e-5f);
        float vLen = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
        float vnx = vx / Math.max(vLen, 1e-5f), vny = vy / Math.max(vLen, 1e-5f), vnz = vz / Math.max(vLen, 1e-5f);

        for (int[] hs : mesh.hSpans) {
            boolean isUp = hs[0] > 0;
            int gy = hs[3];
            if ((isUp && gy == 0) || (!isUp && gy == mesh.gh - 1)) continue;
            float sv = isUp ? (1.0f - gy * invH) : (1.0f - (gy + 1) * invH);
            if (sv <= iMin + 0.005f || sv >= iMax - 0.005f) continue;
            float su0 = Math.max(iMin, hs[1] * invW);
            float su1 = Math.min(iMax, hs[2] * invW);
            if (su1 - su0 < 0.005f) continue;
            float tu0 = uMin + Math.min(su0 + insetU, 0.5f * (su0 + su1)) * uSpan;
            float tu1 = uMin + Math.max(su1 - insetU, 0.5f * (su0 + su1)) * uSpan;
            float tvMid = vMin + ((gy + 0.5f) * invH) * vSpan;
            if (isUp) {
                out.emitQuad(
                        ox + ux * su0 + vx * sv + nx * dMin, oy + uy * su0 + vy * sv + ny * dMin, oz + uz * su0 + vz * sv + nz * dMin, tu0, tvMid,
                        ox + ux * su1 + vx * sv + nx * dMin, oy + uy * su1 + vy * sv + ny * dMin, oz + uz * su1 + vz * sv + nz * dMin, tu1, tvMid,
                        ox + ux * su1 + vx * sv + nx * dMax, oy + uy * su1 + vy * sv + ny * dMax, oz + uz * su1 + vz * sv + nz * dMax, tu1, tvMid,
                        ox + ux * su0 + vx * sv + nx * dMax, oy + uy * su0 + vy * sv + ny * dMax, oz + uz * su0 + vz * sv + nz * dMax, tu0, tvMid,
                        vnx, vny, vnz);
            } else {
                out.emitQuad(
                        ox + ux * su0 + vx * sv + nx * dMax, oy + uy * su0 + vy * sv + ny * dMax, oz + uz * su0 + vz * sv + nz * dMax, tu0, tvMid,
                        ox + ux * su1 + vx * sv + nx * dMax, oy + uy * su1 + vy * sv + ny * dMax, oz + uz * su1 + vz * sv + nz * dMax, tu1, tvMid,
                        ox + ux * su1 + vx * sv + nx * dMin, oy + uy * su1 + vy * sv + ny * dMin, oz + uz * su1 + vz * sv + nz * dMin, tu1, tvMid,
                        ox + ux * su0 + vx * sv + nx * dMin, oy + uy * su0 + vy * sv + ny * dMin, oz + uz * su0 + vz * sv + nz * dMin, tu0, tvMid,
                        -vnx, -vny, -vnz);
            }
        }

        for (int[] vs : mesh.vSpans) {
            boolean isRight = vs[0] > 0;
            int gx = vs[1];
            if ((!isRight && gx == 0) || (isRight && gx == mesh.gw - 1)) continue;
            float su = isRight ? ((gx + 1) * invW) : (gx * invW);
            if (su <= iMin + 0.005f || su >= iMax - 0.005f) continue;
            float svTop = Math.min(iMax, 1.0f - vs[2] * invH);
            float svBot = Math.max(iMin, 1.0f - vs[3] * invH);
            if (svTop - svBot < 0.005f) continue;
            float tuMid = uMin + ((gx + 0.5f) * invW) * uSpan;
            float tvTop = vMin + (1.0f - svTop) * vSpan;
            float tvBot = vMin + (1.0f - svBot) * vSpan;
            if (isRight) {
                out.emitQuad(
                        ox + ux * su + vx * svTop + nx * dMax, oy + uy * su + vy * svTop + ny * dMax, oz + uz * su + vz * svTop + nz * dMax, tuMid, tvTop,
                        ox + ux * su + vx * svTop + nx * dMin, oy + uy * su + vy * svTop + ny * dMin, oz + uz * su + vz * svTop + nz * dMin, tuMid, tvTop,
                        ox + ux * su + vx * svBot + nx * dMin, oy + uy * su + vy * svBot + ny * dMin, oz + uz * su + vz * svBot + nz * dMin, tuMid, tvBot,
                        ox + ux * su + vx * svBot + nx * dMax, oy + uy * su + vy * svBot + ny * dMax, oz + uz * su + vz * svBot + nz * dMax, tuMid, tvBot,
                        unx, uny, unz);
            } else {
                out.emitQuad(
                        ox + ux * su + vx * svTop + nx * dMin, oy + uy * su + vy * svTop + ny * dMin, oz + uz * su + vz * svTop + nz * dMin, tuMid, tvTop,
                        ox + ux * su + vx * svTop + nx * dMax, oy + uy * su + vy * svTop + ny * dMax, oz + uz * su + vz * svTop + nz * dMax, tuMid, tvTop,
                        ox + ux * su + vx * svBot + nx * dMax, oy + uy * su + vy * svBot + ny * dMax, oz + uz * su + vz * svBot + nz * dMax, tuMid, tvBot,
                        ox + ux * su + vx * svBot + nx * dMin, oy + uy * su + vy * svBot + ny * dMin, oz + uz * su + vz * svBot + nz * dMin, tuMid, tvBot,
                        -unx, -uny, -unz);
            }
        }
    }

    /**
     * Emits an arbitrary oriented 3D extruded slab in local chunk space:
     * {@code P(su, svUp, d) = origin + uVec * su + vUpVec * svUp + N * d}
     * where {@code su in [0..1]}, {@code svUp = 1 - sy in [0..1]}, {@code d in [dMin..dMax]}.
     * Winding matches {@link FullColumnGreedyMesher} (clockwise top-left, top-right, bottom-right, bottom-left
     * when looking against the face normal).
     */
    private static void emitExtrudedOrientedSlab(
            CachedMaskMesh mesh, float[] suv, QuadEmitter out,
            float ox, float oy, float oz,
            float ux, float uy, float uz,
            float vx, float vy, float vz,
            float nx, float ny, float nz,
            float dMin, float dMax,
            boolean emitOuterPerimeterWalls) {
        final float invW = 1.0f / mesh.gw;
        final float invH = 1.0f / mesh.gh;
        final float uMin = suv[0], vMin = suv[1], uSpan = suv[2] - suv[0], vSpan = suv[3] - suv[1];
        final float insetU = invW * 0.08f;
        final float insetV = invH * 0.08f;

        // Unit U and V directions for side-wall normals
        float uLen = (float) Math.sqrt(ux * ux + uy * uy + uz * uz);
        float unx = ux / Math.max(uLen, 1e-5f), uny = uy / Math.max(uLen, 1e-5f), unz = uz / Math.max(uLen, 1e-5f);
        float vLen = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
        float vnx = vx / Math.max(vLen, 1e-5f), vny = vy / Math.max(vLen, 1e-5f), vnz = vz / Math.max(vLen, 1e-5f);

        // 1. Front (+N at dMax) and Back (-N at dMin) solid greedy rects
        for (int[] r : mesh.rects) {
            float su0 = r[0] * invW;
            float su1 = r[2] * invW;
            float svTop = 1.0f - r[1] * invH;
            float svBot = 1.0f - r[3] * invH;

            float tu0 = uMin + Math.min(su0 + insetU, 0.5f * (su0 + su1)) * uSpan;
            float tu1 = uMin + Math.max(su1 - insetU, 0.5f * (su0 + su1)) * uSpan;
            float tvTop = vMin + Math.min(r[1] * invH + insetV, 0.5f * (r[1] + r[3]) * invH) * vSpan;
            float tvBot = vMin + Math.max(r[3] * invH - insetV, 0.5f * (r[1] + r[3]) * invH) * vSpan;

            // Front face (+N at dMax): TL(su0,svTop), TR(su1,svTop), BR(su1,svBot), BL(su0,svBot)
            out.emitQuad(
                    ox + ux * su0 + vx * svTop + nx * dMax, oy + uy * su0 + vy * svTop + ny * dMax, oz + uz * su0 + vz * svTop + nz * dMax, tu0, tvTop,
                    ox + ux * su1 + vx * svTop + nx * dMax, oy + uy * su1 + vy * svTop + ny * dMax, oz + uz * su1 + vz * svTop + nz * dMax, tu1, tvTop,
                    ox + ux * su1 + vx * svBot + nx * dMax, oy + uy * su1 + vy * svBot + ny * dMax, oz + uz * su1 + vz * svBot + nz * dMax, tu1, tvBot,
                    ox + ux * su0 + vx * svBot + nx * dMax, oy + uy * su0 + vy * svBot + ny * dMax, oz + uz * su0 + vz * svBot + nz * dMax, tu0, tvBot,
                    nx, ny, nz);

            // Back face (-N at dMin): TL(su1,svTop), TR(su0,svTop), BR(su0,svBot), BL(su1,svBot)
            out.emitQuad(
                    ox + ux * su1 + vx * svTop + nx * dMin, oy + uy * su1 + vy * svTop + ny * dMin, oz + uz * su1 + vz * svTop + nz * dMin, tu1, tvTop,
                    ox + ux * su0 + vx * svTop + nx * dMin, oy + uy * su0 + vy * svTop + ny * dMin, oz + uz * su0 + vz * svTop + nz * dMin, tu0, tvTop,
                    ox + ux * su0 + vx * svBot + nx * dMin, oy + uy * su0 + vy * svBot + ny * dMin, oz + uz * su0 + vz * svBot + nz * dMin, tu0, tvBot,
                    ox + ux * su1 + vx * svBot + nx * dMin, oy + uy * su1 + vy * svBot + ny * dMin, oz + uz * su1 + vz * svBot + nz * dMin, tu1, tvBot,
                    -nx, -ny, -nz);
        }

        // 2. Horizontal boundary extrusion walls (+Vup / -Vup)
        for (int[] hs : mesh.hSpans) {
            boolean isUp = hs[0] > 0;
            int gy = hs[3];
            if (!emitOuterPerimeterWalls && ((isUp && gy == 0) || (!isUp && gy == mesh.gh - 1))) {
                continue;
            }
            float su0 = hs[1] * invW;
            float su1 = hs[2] * invW;
            float sv = isUp ? (1.0f - gy * invH) : (1.0f - (gy + 1) * invH);
            float tu0 = uMin + Math.min(su0 + insetU, 0.5f * (su0 + su1)) * uSpan;
            float tu1 = uMin + Math.max(su1 - insetU, 0.5f * (su0 + su1)) * uSpan;
            float tvMid = vMin + ((gy + 0.5f) * invH) * vSpan;

            if (isUp) {
                // Normal +Vup: back-left(su0,dMin), back-right(su1,dMin), front-right(su1,dMax), front-left(su0,dMax)
                out.emitQuad(
                        ox + ux * su0 + vx * sv + nx * dMin, oy + uy * su0 + vy * sv + ny * dMin, oz + uz * su0 + vz * sv + nz * dMin, tu0, tvMid,
                        ox + ux * su1 + vx * sv + nx * dMin, oy + uy * su1 + vy * sv + ny * dMin, oz + uz * su1 + vz * sv + nz * dMin, tu1, tvMid,
                        ox + ux * su1 + vx * sv + nx * dMax, oy + uy * su1 + vy * sv + ny * dMax, oz + uz * su1 + vz * sv + nz * dMax, tu1, tvMid,
                        ox + ux * su0 + vx * sv + nx * dMax, oy + uy * su0 + vy * sv + ny * dMax, oz + uz * su0 + vz * sv + nz * dMax, tu0, tvMid,
                        vnx, vny, vnz);
            } else {
                // Normal -Vup: front-left(su0,dMax), front-right(su1,dMax), back-right(su1,dMin), back-left(su0,dMin)
                out.emitQuad(
                        ox + ux * su0 + vx * sv + nx * dMax, oy + uy * su0 + vy * sv + ny * dMax, oz + uz * su0 + vz * sv + nz * dMax, tu0, tvMid,
                        ox + ux * su1 + vx * sv + nx * dMax, oy + uy * su1 + vy * sv + ny * dMax, oz + uz * su1 + vz * sv + nz * dMax, tu1, tvMid,
                        ox + ux * su1 + vx * sv + nx * dMin, oy + uy * su1 + vy * sv + ny * dMin, oz + uz * su1 + vz * sv + nz * dMin, tu1, tvMid,
                        ox + ux * su0 + vx * sv + nx * dMin, oy + uy * su0 + vy * sv + ny * dMin, oz + uz * su0 + vz * sv + nz * dMin, tu0, tvMid,
                        -vnx, -vny, -vnz);
            }
        }

        // 3. Vertical boundary extrusion walls (+U / -U)
        for (int[] vs : mesh.vSpans) {
            boolean isRight = vs[0] > 0;
            int gx = vs[1];
            if (!emitOuterPerimeterWalls && ((!isRight && gx == 0) || (isRight && gx == mesh.gw - 1))) {
                continue;
            }
            float su = isRight ? ((gx + 1) * invW) : (gx * invW);
            float svTop = 1.0f - vs[2] * invH;
            float svBot = 1.0f - vs[3] * invH;
            float tuMid = uMin + ((gx + 0.5f) * invW) * uSpan;
            float tvTop = vMin + Math.min(vs[2] * invH + insetV, 0.5f * (vs[2] + vs[3]) * invH) * vSpan;
            float tvBot = vMin + Math.max(vs[3] * invH - insetV, 0.5f * (vs[2] + vs[3]) * invH) * vSpan;

            if (isRight) {
                // Normal +U: TL(dMax,svTop), TR(dMin,svTop), BR(dMin,svBot), BL(dMax,svBot)
                out.emitQuad(
                        ox + ux * su + vx * svTop + nx * dMax, oy + uy * su + vy * svTop + ny * dMax, oz + uz * su + vz * svTop + nz * dMax, tuMid, tvTop,
                        ox + ux * su + vx * svTop + nx * dMin, oy + uy * su + vy * svTop + ny * dMin, oz + uz * su + vz * svTop + nz * dMin, tuMid, tvTop,
                        ox + ux * su + vx * svBot + nx * dMin, oy + uy * su + vy * svBot + ny * dMin, oz + uz * su + vz * svBot + nz * dMin, tuMid, tvBot,
                        ox + ux * su + vx * svBot + nx * dMax, oy + uy * su + vy * svBot + ny * dMax, oz + uz * su + vz * svBot + nz * dMax, tuMid, tvBot,
                        unx, uny, unz);
            } else {
                // Normal -U: TL(dMin,svTop), TR(dMax,svTop), BR(dMax,svBot), BL(dMin,svBot)
                out.emitQuad(
                        ox + ux * su + vx * svTop + nx * dMin, oy + uy * su + vy * svTop + ny * dMin, oz + uz * su + vz * svTop + nz * dMin, tuMid, tvTop,
                        ox + ux * su + vx * svTop + nx * dMax, oy + uy * su + vy * svTop + ny * dMax, oz + uz * su + vz * svTop + nz * dMax, tuMid, tvTop,
                        ox + ux * su + vx * svBot + nx * dMax, oy + uy * su + vy * svBot + ny * dMax, oz + uz * su + vz * svBot + nz * dMax, tuMid, tvBot,
                        ox + ux * su + vx * svBot + nx * dMin, oy + uy * su + vy * svBot + ny * dMin, oz + uz * su + vz * svBot + nz * dMin, tuMid, tvBot,
                        -unx, -uny, -unz);
            }
        }
    }

    @FunctionalInterface
    public interface QuadEmitter {
        void emitQuad(
                float x0, float y0, float z0, float u0, float v0,
                float x1, float y1, float z1, float u1, float v1,
                float x2, float y2, float z2, float u2, float v2,
                float x3, float y3, float z3, float u3, float v3,
                float nx, float ny, float nz);
    }

    /**
     * Precomputed greedy rectangles and horizontal/vertical silhouette boundary spans for a 2D alpha mask.
     */
    public record CachedMaskMesh(
            int gw,
            int gh,
            boolean hasCutoutHoles,
            List<int[]> rects,  // [gx0, gy0, gx1, gy1]
            List<int[]> hSpans, // [dirSign (+1=UP, -1=DOWN), gx0, gx1, gy]
            List<int[]> vSpans  // [dirSign (-1=WEST, +1=EAST), gx, gy0, gy1]
    ) {
    }


}
