

import net.minecraft.client.gui.font.FontTexture;
import org.spongepowered.asm.mixin.Mixin;

/**
 * FontTextureMixin — intentionally empty.
 *
 * JingZero operates on a full Skia + Vulkan pipeline.
 * Minecraft's Blaze3D GL atlas (FontTexture) is never used, so no
 * atlas-size or filter-mode manipulation is needed here.
 */
@Mixin(value = FontTexture.class, remap = false)
public abstract class FontTextureMixin {
    // No-op: all font rendering goes through SkiaTextRenderer / TelemetryOverlay.
}
