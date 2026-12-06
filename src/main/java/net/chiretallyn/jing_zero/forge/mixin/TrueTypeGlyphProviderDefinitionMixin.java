package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.font.GlyphProvider;
import com.mojang.blaze3d.font.TrueTypeGlyphProvider;
import com.mojang.blaze3d.platform.TextureUtil;
import net.chiretallyn.jing_zero.ui.PanamaStbSkiaBridge;
import net.minecraft.client.gui.font.providers.TrueTypeGlyphProviderDefinition;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;

/**
 * Pure {@code @Overwrite} Mixin routing {@link TrueTypeGlyphProviderDefinition}
 * directly to {@link PanamaStbSkiaBridge} (Skia {@code SkTypeface} / {@code SkFont}).
 */
@Mixin(value = TrueTypeGlyphProviderDefinition.class, remap = false)
public abstract class TrueTypeGlyphProviderDefinitionMixin {

    @Shadow
    @Final
    private ResourceLocation location;
    @Shadow
    @Final
    private float size;
    @Shadow
    @Final
    private float oversample;
    @Shadow
    @Final
    private TrueTypeGlyphProviderDefinition.Shift shift;
    @Shadow
    @Final
    private String skip;

    /**
     * @author JingZero
     * @reason Load TrueType font directly through Skia SkFontMgr + SkTypeface
     */
    @Overwrite(aliases = {"m_286066_"})
    private GlyphProvider load(ResourceManager resourceManager) throws IOException {
        STBTTFontinfo fontInfo = null;
        ByteBuffer fontBuf = null;
        try (InputStream stream = resourceManager.open(this.location.withPrefix("font/"))) {
            fontInfo = PanamaStbSkiaBridge.stbttFontinfoMalloc();
            fontBuf = TextureUtil.readResource(stream);
            fontBuf.flip();
            if (!PanamaStbSkiaBridge.stbtt_InitFont(fontInfo, fontBuf)) {
                throw new IOException("Invalid font (Skia SkFontMgr_makeFromData failed)");
            }
            return new TrueTypeGlyphProvider(
                    fontBuf, fontInfo, this.size, this.oversample, this.shift.x(), this.shift.y(), this.skip);
        } catch (Exception ex) {
            if (fontInfo != null) {
                PanamaStbSkiaBridge.stbttFontinfoFree(fontInfo);
            }
            if (fontBuf != null) {
                MemoryUtil.memFree(fontBuf);
            }
            throw ex;
        }
    }
}
