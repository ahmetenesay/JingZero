package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.chiretallyn.jing_zero.entity.Item2DMeshExtractor;
import net.chiretallyn.jing_zero.vulkan.texture.Ktx2TextureLoader;
import net.minecraft.client.renderer.block.model.BlockElement;
import net.minecraft.client.renderer.block.model.ItemModelGenerator;
import net.minecraft.client.renderer.texture.SpriteContents;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Unique;

import java.util.List;

/**
 * Watertight, mip-scaled 2D-to-3D item extrusion in {@link ItemModelGenerator}:
 * <ul>
 *   <li>Scales 2D extraction grid directly from {@code JZVideoConfig.baseTextureMipLevel}
 *       (Mip 0 = 1024px down to Mip 6 = 16px) using real KTX2 diffuse alpha mips.</li>
 *   <li>Emits greedy-merged solid FRONT (+Z), BACK (-Z), and SIDE (UP/DOWN/WEST/EAST)
 *       quads from the exact same binary solid mask so item borders are 100% watertight
 *       with zero transparent/faded slits.</li>
 * </ul>
 */
@Mixin(value = ItemModelGenerator.class, remap = false)
public abstract class ItemModelGeneratorMixin {

    @Unique
    private static final int JZ_ALPHA_THRESHOLD = Item2DMeshExtractor.DEFAULT_ALPHA_THRESHOLD;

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
            int activeMip = Item2DMeshExtractor.resolveActiveBaseMipLevel();
            return Item2DMeshExtractor.loadKtx2ItemMaskAtMip(itemName, activeMip);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * @author JingZero
     * @reason Watertight greedy front+back+side item mesh extraction scaled to active baseTextureMipLevel
     */
    @Overwrite(aliases = {"m_111638_"})
    public List<BlockElement> processFrames(int layerIndex, String textureKey, SpriteContents sprite) {
        Ktx2TextureLoader.AlphaMaskGrid ktx2Grid = jz$tryLoadKtx2ItemMask(sprite);
        if (ktx2Grid != null) {
            return Item2DMeshExtractor.buildWatertightBlockElements(
                    layerIndex, textureKey, ktx2Grid.solid(), ktx2Grid.width(), ktx2Grid.height());
        }

        // Modded/non-KTX2 fallback: extract watertight front+back+side mesh from sprite NativeImage
        int rawW = Math.max(1, sprite.width());
        int rawH = Math.max(1, sprite.height());
        NativeImage img = sprite.getOriginalImage();
        if (img == null) {
            return List.of();
        }
        int imgW = img.getWidth();
        int imgH = img.getHeight();
        int frameCount = Math.max(1, imgH / rawH);
        int activeMip = Item2DMeshExtractor.resolveActiveBaseMipLevel();
        int targetMaxDim = Math.max(16, 1024 >> activeMip);
        int maxDim = Math.max(rawW, rawH);
        int step = maxDim > targetMaxDim ? Math.max(1, maxDim / targetMaxDim) : 1;
        int gw = Math.max(1, (rawW + step - 1) / step);
        int gh = Math.max(1, (rawH + step - 1) / step);

        boolean[] solid = new boolean[gw * gh];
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
        return Item2DMeshExtractor.buildWatertightBlockElements(layerIndex, textureKey, solid, gw, gh);
    }
}
