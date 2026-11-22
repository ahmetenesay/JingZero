package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.vulkan.texture.VulkanPbrMaterialManager;
import net.minecraft.client.renderer.texture.SpriteLoader;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Bridges Minecraft's {@link TextureAtlas} sprite UV regions directly to Minesharp's
 * per-block KTX2 folder and 6-face suffix architecture in {@link VulkanPbrMaterialManager}.
 * <p>
 * Supports both:
 * <ul>
 *   <li><b>Option B (Progressive Extinguish - Default):</b> Extinguishes vanilla block textures
 *       for all blocks that have a Minesharp KTX2 folder while keeping fallback for unfinished blocks.</li>
 *   <li><b>Option A (Full Vanilla Block Extinguish):</b> When
 *       {@link VulkanPbrMaterialManager#EXTINGUISH_ALL_VANILLA_BLOCK_TEXTURES} is {@code true},
 *       extinguishes 100% of vanilla block atlas textures in 3D terrain rendering.</li>
 * </ul>
 */
@Mixin(value = TextureAtlas.class, remap = false)
public abstract class TextureAtlasMixin {

    @Shadow(aliases = {"f_118264_"})
    private Map<ResourceLocation, TextureAtlasSprite> texturesByName;

    @Shadow(aliases = {"f_118265_"})
    private ResourceLocation location;

    @Inject(method = {"upload", "m_247065_"}, at = @At("RETURN"))
    private void jingZero$onAtlasUpload(SpriteLoader.Preparations preparations, CallbackInfo ci) {
        try {
            if (location == null || !TextureAtlas.LOCATION_BLOCKS.equals(location) || texturesByName == null) {
                return;
            }
            int atlasTexId = ((net.minecraft.client.renderer.texture.AbstractTexture) (Object) this).getId();
            net.chiretallyn.jing_zero.vulkan.texture.VulkanTextureManager.getInstance().setBlockAtlasTextureId(atlasTexId);
            VulkanPbrMaterialManager mgr = VulkanPbrMaterialManager.getInstance();
            mgr.clearBlockAtlasSprites();
            int linkedCount = 0;
            int totalSprites = 0;
            for (Map.Entry<ResourceLocation, TextureAtlasSprite> entry : texturesByName.entrySet()) {
                ResourceLocation spriteId = entry.getKey();
                TextureAtlasSprite sprite = entry.getValue();
                if (spriteId == null || sprite == null) continue;
                totalSprites++;
                float rawU0 = (sprite instanceof net.chiretallyn.jing_zero.vulkan.texture.JingZeroKtx2SpriteAccess acc)
                        ? acc.jingZero$getRawAtlasU0() : sprite.getU0();
                float rawU1 = (sprite instanceof net.chiretallyn.jing_zero.vulkan.texture.JingZeroKtx2SpriteAccess acc)
                        ? acc.jingZero$getRawAtlasU1() : sprite.getU1();
                float rawV0 = (sprite instanceof net.chiretallyn.jing_zero.vulkan.texture.JingZeroKtx2SpriteAccess acc)
                        ? acc.jingZero$getRawAtlasV0() : sprite.getV0();
                float rawV1 = (sprite instanceof net.chiretallyn.jing_zero.vulkan.texture.JingZeroKtx2SpriteAccess acc)
                        ? acc.jingZero$getRawAtlasV1() : sprite.getV1();

                VulkanPbrMaterialManager.AtlasSpriteKtx2Entry ktx2Entry = mgr.registerBlockAtlasSpriteEntry(
                        spriteId.getNamespace(),
                        spriteId.getPath(),
                        rawU0,
                        rawU1,
                        rawV0,
                        rawV1);
                if (sprite instanceof net.chiretallyn.jing_zero.vulkan.texture.JingZeroKtx2SpriteAccess acc) {
                    acc.jingZero$bindKtx2Entry(ktx2Entry);
                }
                if (ktx2Entry != null) {
                    linkedCount++;
                }
            }
            org.slf4j.LoggerFactory.getLogger(TextureAtlasMixin.class).info(
                    "[TextureAtlasMixin] Minesharp KTX2 Atlas Bridge armed: {}/{} block sprites linked to 1K 5-Channel KTX2 slices (Mode={}).",
                    linkedCount,
                    totalSprites,
                    VulkanPbrMaterialManager.EXTINGUISH_ALL_VANILLA_BLOCK_TEXTURES
                            ? "A_FULL_MINESHARP_KTX2_ONLY"
                            : "B_HYBRID_EXTINGUISH_MATERIALIZED"
            );
        } catch (Throwable t) {
            org.slf4j.LoggerFactory.getLogger(TextureAtlasMixin.class)
                    .warn("[TextureAtlasMixin] Failed linking Minesharp KTX2 atlas sprites: {}", t.getMessage());
        }
    }
}
