package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.gui.screens.FaviconTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * FaviconTextureMixin:
 * Extends Minecraft's hardcoded 64x64 world/server icon limitation to support up to 512x512 pixels.
 * If the image is larger than 512x512 or not square, it is automatically rescaled to 512x512.
 */
@Mixin(value = FaviconTexture.class, remap = false)
public abstract class FaviconTextureMixin {

    @Shadow @Final private TextureManager textureManager;
    @Shadow @Final private ResourceLocation textureLocation;
    @Shadow private DynamicTexture texture;

    @Shadow protected abstract void checkOpen();
    @Shadow public abstract void clear();

    @Inject(method = {"upload", "m_289201_"}, at = @At("HEAD"), cancellable = true)
    private void onUpload(NativeImage image, CallbackInfo ci) {
        ci.cancel();
        try {
            this.checkOpen();

            NativeImage processedImage = image;
            int width = image.getWidth();
            int height = image.getHeight();

            // Support up to 512x512. If larger or non-square, resize to 512x512.
            if (width > 512 || height > 512 || width != height) {
                NativeImage resized = new NativeImage(512, 512, false);
                image.resizeSubRectTo(0, 0, width, height, resized);
                image.close();
                processedImage = resized;
            }

            if (this.texture == null) {
                this.texture = new DynamicTexture(processedImage);
            } else {
                this.texture.setPixels(processedImage);
                this.texture.upload();
            }

            this.textureManager.register(this.textureLocation, this.texture);
        } catch (Throwable t) {
            image.close();
            this.clear();
            throw new RuntimeException("Failed to upload favicon/world icon", t);
        }
    }
}
