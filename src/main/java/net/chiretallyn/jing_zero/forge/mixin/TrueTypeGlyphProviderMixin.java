package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.font.TrueTypeGlyphProvider;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.chiretallyn.jing_zero.ui.PanamaStbSkiaBridge;
import org.lwjgl.stb.STBTTFontinfo;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Overwrite;
import org.spongepowered.asm.mixin.Shadow;

import javax.annotation.Nullable;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

/**
 * Pure {@code @Overwrite} Mixin routing {@link TrueTypeGlyphProvider}
 * directly to {@link PanamaStbSkiaBridge} (Skia {@code SkFont} metrics, glyph lookup,
 * bounds, and rasterization) without any Mixin inner classes.
 */
@Mixin(value = TrueTypeGlyphProvider.class, remap = false)
public abstract class TrueTypeGlyphProviderMixin {

    @Shadow
    private ByteBuffer fontMemory;
    @Shadow
    private STBTTFontinfo font;
    @Shadow
    @Final
    float oversample;
    @Shadow
    @Final
    private IntSet skip;
    @Shadow
    @Final
    float shiftX;
    @Shadow
    @Final
    float shiftY;
    @Shadow
    @Final
    float pointScale;
    @Shadow
    @Final
    float ascent;

    @Shadow
    abstract STBTTFontinfo validateFontOpen();

    /**
     * @author JingZero
     * @reason Lookup and measure TrueType glyphs directly via Skia SkFont
     */
    @Overwrite(aliases = {"m_214022_"})
    @Nullable
    public GlyphInfo getGlyph(int codepoint) {
        STBTTFontinfo fontInfo = this.validateFontOpen();
        if (this.skip.contains(codepoint)) {
            return null;
        }
        int glyphIndex = PanamaStbSkiaBridge.stbtt_FindGlyphIndex(fontInfo, codepoint);
        if (glyphIndex == 0) {
            return null;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer adv = stack.mallocInt(1);
            IntBuffer lsb = stack.mallocInt(1);
            IntBuffer ix0 = stack.mallocInt(1);
            IntBuffer iy0 = stack.mallocInt(1);
            IntBuffer ix1 = stack.mallocInt(1);
            IntBuffer iy1 = stack.mallocInt(1);
            PanamaStbSkiaBridge.stbtt_GetGlyphHMetrics(fontInfo, glyphIndex, adv, lsb);
            float scale = this.pointScale;
            PanamaStbSkiaBridge.stbtt_GetGlyphBitmapBoxSubpixel(
                    fontInfo, glyphIndex, scale, scale, this.shiftX, this.shiftY, ix0, iy0, ix1, iy1);
            int width = ix1.get(0) - ix0.get(0);
            int height = iy1.get(0) - iy0.get(0);
            float advance = (float) adv.get(0) * scale / this.oversample;
            if (width <= 0 || height <= 0) {
                return (GlyphInfo.SpaceGlyphInfo) () -> advance;
            }
            return PanamaStbSkiaBridge.createTrueTypeGlyph(
                    fontInfo, glyphIndex, width, height,
                    ix0.get(0), iy0.get(0), scale,
                    this.shiftX, this.shiftY, this.oversample, this.ascent, advance);
        }
    }

    /**
     * @author JingZero
     * @reason Free Skia font registry entry & native font buffer cleanly
     */
    @Overwrite
    public void close() {
        if (this.font != null) {
            PanamaStbSkiaBridge.stbttFontinfoFree(this.font);
            this.font = null;
        }
        if (this.fontMemory != null) {
            MemoryUtil.memFree(this.fontMemory);
            this.fontMemory = null;
        }
    }
}
