package net.chiretallyn.jing_zero.forge.mixin;

import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.mojang.blaze3d.platform.NativeImage;
import net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader;
import net.minecraft.client.renderer.block.model.BlockElement;
import net.minecraft.client.renderer.block.model.BlockElementFace;
import net.minecraft.client.renderer.block.model.BlockFaceUV;
import net.minecraft.client.renderer.block.model.ItemModelGenerator;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;

/**
 * Hardens {@link ItemModelGenerator} for high-resolution (256px-1024px+) and KTX2-backed item sprites:
 * <ul>
 *   <li>Uses a strict {@code alpha >= 128} binary threshold instead of {@code alpha != 0}, preventing
 *       BC7/upscale alpha fringe from extruding stray spikes or floating shards.</li>
 *   <li>Applies morphological despeckle + connected-island pruning on HD sprites (&gt;16px) so
 *       1-pixel noise or detached artifacts never generate floating geometry.</li>
 *   <li>Downsamples extrusion span detection to an adaptive grid (&le;128px) while keeping full
 *       1K UV mapping on front/back faces, cutting polygon bloat and eliminating micro-jaggies.</li>
 *   <li>Applies a slight UV inset on side faces to prevent black transparent-border texel bleeding.</li>
 * </ul>
 */
@Mixin(value = ItemModelGenerator.class, remap = false)
public abstract class ItemModelGeneratorMixin {

    @Unique
    private static final float JZ_MIN_Z = 7.5F;
    @Unique
    private static final float JZ_MAX_Z = 8.5F;
    @Unique
    private static final int JZ_ALPHA_THRESHOLD = 128;
    @Unique
    private static final int JZ_MAX_EXTRUSION_GRID = 128;

    @Unique
    private static void jz$despeckleAndPrune(boolean[] solid, int gw, int gh) {
        // Remove only truly isolated 1px floating dust (0 of 8 neighbors solid) so 1px diagonal sword/spear/arrow tips survive intact
        boolean[] copy = solid.clone();
        for (int y = 0; y < gh; y++) {
            for (int x = 0; x < gw; x++) {
                int idx = y * gw + x;
                if (!copy[idx]) {
                    continue;
                }
                int n = 0;
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = y + dy;
                    if (ny < 0 || ny >= gh) continue;
                    int row = ny * gw;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0) continue;
                        int nx = x + dx;
                        if (nx >= 0 && nx < gw && copy[row + nx]) {
                            n++;
                        }
                    }
                }
                if (n == 0) {
                    solid[idx] = false;
                }
            }
        }

        // Remove tiny disconnected islands (< max(4, (gw * gh) / 1024) pixels) using 8-connectivity so diagonal tips stay attached
        int minIsland = Math.max(4, (gw * gh) / 1024);
        boolean[] visited = new boolean[gw * gh];
        int[] component = new int[gw * gh];
        ArrayDeque<Integer> queue = new ArrayDeque<>();

        for (int i = 0; i < solid.length; i++) {
            if (!solid[i] || visited[i]) {
                continue;
            }
            int count = 0;
            visited[i] = true;
            queue.add(i);
            while (!queue.isEmpty()) {
                int cur = queue.poll();
                component[count++] = cur;
                int cx = cur % gw;
                int cy = cur / gw;
                for (int dy = -1; dy <= 1; dy++) {
                    int ny = cy + dy;
                    if (ny < 0 || ny >= gh) continue;
                    int row = ny * gw;
                    for (int dx = -1; dx <= 1; dx++) {
                        if (dx == 0 && dy == 0) continue;
                        int nx = cx + dx;
                        if (nx >= 0 && nx < gw) {
                            int nIdx = row + nx;
                            if (solid[nIdx] && !visited[nIdx]) {
                                visited[nIdx] = true;
                                queue.add(nIdx);
                            }
                        }
                    }
                }
            }
            if (count < minIsland) {
                for (int k = 0; k < count; k++) {
                    solid[component[k]] = false;
                }
            }
        }
    }

    @Unique
    private static void jz$addHorizontalSpan(
            List<BlockElement> out, int layerIndex, String textureKey,
            Direction dir, int gx0, int gx1, int gy,
            float cellW, float cellH, float uvInsetX, float uvInsetY) {
        float x0 = gx0 * cellW;
        float x1 = gx1 * cellW;
        float yTop = 16.0F - gy * cellH;
        float yBot = 16.0F - (gy + 1) * cellH;

        float u0 = x0 + uvInsetX;
        float u1 = x1 - uvInsetX;
        if (u1 <= u0) {
            float uMid = 0.5F * (x0 + x1);
            float uHalf = Math.min(cellW * 0.12F, 0.02F);
            u0 = uMid - uHalf;
            u1 = uMid + uHalf;
        }
        // Pin V strictly inside the center of the solid edge row so FP16 UV quantization never falls onto alpha=0
        float vMid = (gy + 0.5F) * cellH;
        float vHalf = Math.min(cellH * 0.12F, 0.02F);
        float v0 = vMid - vHalf;
        float v1 = vMid + vHalf;

        Map<Direction, BlockElementFace> faces = Maps.newHashMap();
        faces.put(dir, new BlockElementFace(null, layerIndex, textureKey, new BlockFaceUV(new float[]{u0, v0, u1, v1}, 0)));
        float fy = (dir == Direction.UP) ? yTop : yBot;
        out.add(new BlockElement(new Vector3f(x0, fy, JZ_MIN_Z), new Vector3f(x1, fy, JZ_MAX_Z), faces, null, true));
    }

    @Unique
    private static void jz$addVerticalSpan(
            List<BlockElement> out, int layerIndex, String textureKey,
            Direction dir, int gx, int gy0, int gy1,
            float cellW, float cellH, float uvInsetX, float uvInsetY) {
        float xPos = (dir == Direction.WEST) ? gx * cellW : (gx + 1) * cellW;
        float y0 = 16.0F - gy1 * cellH;
        float y1 = 16.0F - gy0 * cellH;

        // Pin U strictly inside the center of the solid edge column so FP16 UV quantization never falls onto alpha=0
        float uMid = (gx + 0.5F) * cellW;
        float uHalf = Math.min(cellW * 0.12F, 0.02F);
        float u0 = uMid - uHalf;
        float u1 = uMid + uHalf;
        float v0 = gy0 * cellH + uvInsetY;
        float v1 = gy1 * cellH - uvInsetY;
        if (v1 <= v0) {
            float vMid = 0.5F * (gy0 + gy1) * cellH;
            float vHalf = Math.min(cellH * 0.12F, 0.02F);
            v0 = vMid - vHalf;
            v1 = vMid + vHalf;
        }

        Map<Direction, BlockElementFace> faces = Maps.newHashMap();
        faces.put(dir, new BlockElementFace(null, layerIndex, textureKey, new BlockFaceUV(new float[]{u0, v0, u1, v1}, 0)));
        out.add(new BlockElement(new Vector3f(xPos, y0, JZ_MIN_Z), new Vector3f(xPos, y1, JZ_MAX_Z), faces, null, true));
    }

    @Unique
    private static Ktx2TextureLoader.AlphaMaskGrid jz$tryLoadKtx2ItemMask(SpriteContents sprite) {
        if (sprite == null) {
            return null;
        }
        try {
            ResourceLocation name = sprite.name();
            if (name == null) {
                return null;
            }
            String path = name.getPath();
            if (!path.startsWith("item/")) {
                return null;
            }
            String itemName = path.substring("item/".length());
            if (itemName.isEmpty() || itemName.contains("..")) {
                return null;
            }
            String[] candidates = {
                    "/assets/jing_zero/textures/item/" + itemName + "/" + itemName + "_diffuseOriginal.ktx2",
                    "/assets/jing_zero/textures/item/" + itemName + "/" + itemName + "_diffuse.ktx2"
            };
            for (String resPath : candidates) {
                try (InputStream is = ItemModelGeneratorMixin.class.getResourceAsStream(resPath)) {
                    if (is != null) {
                        byte[] bytes = is.readAllBytes();
                        Ktx2TextureLoader.AlphaMaskGrid grid =
                                Ktx2TextureLoader.decodeSolidAlphaMask(bytes, JZ_MAX_EXTRUSION_GRID, JZ_ALPHA_THRESHOLD);
                        if (grid != null) {
                            return grid;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /**
     * @author JingZero
     * @reason Robust binary-alpha, despeckled, adaptive-grid item mesh extrusion for HD/KTX2 sprites
     */
    @Overwrite(aliases = {"m_111638_"})
    public List<BlockElement> processFrames(int layerIndex, String textureKey, SpriteContents sprite) {
        List<BlockElement> elements = Lists.newArrayList();
        int rawW = Math.max(1, sprite.width());
        int rawH = Math.max(1, sprite.height());

        // 1. Front & Back full-quad face (always full 0..16 UV)
        Map<Direction, BlockElementFace> frontBack = Maps.newHashMap();
        frontBack.put(Direction.SOUTH, new BlockElementFace(null, layerIndex, textureKey, new BlockFaceUV(new float[]{0.0F, 0.0F, 16.0F, 16.0F}, 0)));
        frontBack.put(Direction.NORTH, new BlockElementFace(null, layerIndex, textureKey, new BlockFaceUV(new float[]{16.0F, 0.0F, 0.0F, 16.0F}, 0)));
        elements.add(new BlockElement(new Vector3f(0.0F, 0.0F, JZ_MIN_Z), new Vector3f(16.0F, 16.0F, JZ_MAX_Z), frontBack, null, true));

        int gw = 0;
        int gh = 0;
        boolean[] solid = null;

        // Prefer the actual 1K KTX2 alpha silhouette so 3D extruded side walls match the KTX2 blade/edges
        // instead of extruding a mismatched 16x16 vanilla PNG staircase that creates edge spikes.
        Ktx2TextureLoader.AlphaMaskGrid ktx2Grid = jz$tryLoadKtx2ItemMask(sprite);
        if (ktx2Grid != null) {
            gw = ktx2Grid.width();
            gh = ktx2Grid.height();
            solid = ktx2Grid.solid();
        } else {
            NativeImage img = sprite.getOriginalImage();
            if (img == null) {
                return elements;
            }

            int imgW = img.getWidth();
            int imgH = img.getHeight();
            int frameCount = Math.max(1, imgH / rawH);

            // 2. Adaptive grid resolution for extrusion (keeps <= 128x128 for fast, clean side walls)
            int maxDim = Math.max(rawW, rawH);
            int step = maxDim > JZ_MAX_EXTRUSION_GRID ? Math.max(1, maxDim / JZ_MAX_EXTRUSION_GRID) : 1;
            gw = Math.max(1, (rawW + step - 1) / step);
            gh = Math.max(1, (rawH + step - 1) / step);

            solid = new boolean[gw * gh];
            for (int gy = 0; gy < gh; gy++) {
                int y0 = gy * step;
                int y1 = Math.min(rawH, y0 + step);
                for (int gx = 0; gx < gw; gx++) {
                    int x0 = gx * step;
                    int x1 = Math.min(rawW, x0 + step);
                    int hits = 0;
                    int total = 0;
                    for (int y = y0; y < y1; y++) {
                        for (int x = x0; x < x1; x++) {
                            total++;
                            boolean pixelSolid = false;
                            for (int f = 0; f < frameCount; f++) {
                                int fy = f * rawH + y;
                                if (x < imgW && fy < imgH) {
                                    int abgr = img.getPixelRGBA(x, fy);
                                    int alpha = (abgr >>> 24) & 0xFF;
                                    if (alpha >= JZ_ALPHA_THRESHOLD) {
                                        pixelSolid = true;
                                        break;
                                    }
                                }
                            }
                            if (pixelSolid) {
                                hits++;
                            }
                        }
                    }
                    solid[gy * gw + gx] = hits * 2 >= total;
                }
            }
        }

        // 3. Morphological despeckle & tiny-island pruning for HD textures (>16px)
        if (gw > 16 || gh > 16 || rawW > 16 || rawH > 16) {
            jz$despeckleAndPrune(solid, gw, gh);
        }

        // 4. Greedy horizontal/vertical span emission with safe UV inset
        float cellW = 16.0F / (float) gw;
        float cellH = 16.0F / (float) gh;
        float uvInsetX = Math.min(cellW * 0.25F, 0.03F);
        float uvInsetY = Math.min(cellH * 0.25F, 0.03F);

        // Horizontal edges: UP (top of solid) & DOWN (bottom of solid)
        for (int gy = 0; gy < gh; gy++) {
            int runStartUp = -1;
            int runStartDown = -1;
            for (int gx = 0; gx <= gw; gx++) {
                boolean cur = gx < gw && solid[gy * gw + gx];
                boolean above = gx < gw && gy > 0 && solid[(gy - 1) * gw + gx];
                boolean below = gx < gw && gy + 1 < gh && solid[(gy + 1) * gw + gx];

                boolean needUp = cur && !above;
                if (needUp && runStartUp < 0) {
                    runStartUp = gx;
                } else if (!needUp && runStartUp >= 0) {
                    jz$addHorizontalSpan(elements, layerIndex, textureKey, Direction.UP, runStartUp, gx, gy, cellW, cellH, uvInsetX, uvInsetY);
                    runStartUp = -1;
                }

                boolean needDown = cur && !below;
                if (needDown && runStartDown < 0) {
                    runStartDown = gx;
                } else if (!needDown && runStartDown >= 0) {
                    jz$addHorizontalSpan(elements, layerIndex, textureKey, Direction.DOWN, runStartDown, gx, gy, cellW, cellH, uvInsetX, uvInsetY);
                    runStartDown = -1;
                }
            }
        }

        // Vertical edges: LEFT (west of solid) & RIGHT (east of solid)
        for (int gx = 0; gx < gw; gx++) {
            int runStartLeft = -1;
            int runStartRight = -1;
            for (int gy = 0; gy <= gh; gy++) {
                boolean cur = gy < gh && solid[gy * gw + gx];
                boolean left = gy < gh && gx > 0 && solid[gy * gw + (gx - 1)];
                boolean right = gy < gh && gx + 1 < gw && solid[gy * gw + (gx + 1)];

                boolean needLeft = cur && !left;
                if (needLeft && runStartLeft < 0) {
                    runStartLeft = gy;
                } else if (!needLeft && runStartLeft >= 0) {
                    jz$addVerticalSpan(elements, layerIndex, textureKey, Direction.WEST, gx, runStartLeft, gy, cellW, cellH, uvInsetX, uvInsetY);
                    runStartLeft = -1;
                }

                boolean needRight = cur && !right;
                if (needRight && runStartRight < 0) {
                    runStartRight = gy;
                } else if (!needRight && runStartRight >= 0) {
                    jz$addVerticalSpan(elements, layerIndex, textureKey, Direction.EAST, gx, runStartRight, gy, cellW, cellH, uvInsetX, uvInsetY);
                    runStartRight = -1;
                }
            }
        }

        return elements;
    }
}
