package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.font.SheetGlyphInfo;
import com.mojang.blaze3d.font.TrueTypeGlyphProvider;
import com.mojang.blaze3d.platform.NativeImage;
import it.unimi.dsi.fastutil.ints.IntSet;
import net.chiretallyn.jing_zero.ui.PanamaStbSkiaBridge;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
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
import java.util.function.Function;

/**
 * Pure {@code @Overwrite} Mixin routing {@link TrueTypeGlyphProvider}
 * directly to {@link PanamaStbSkiaBridge} (Skia {@code SkFont} metrics, glyph lookup,
 * bounds, and rasterization).
 */
@Mixin(value = TrueTypeGlyphProvider.class, remap = false)
public abstract class TrueTypeGlyphProviderMixin {

    @Shadow
    @Final
    float oversample;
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
    private ByteBuffer fontMemory;
    @Shadow
    private STBTTFontinfo font;
    @Shadow
    @Final
    private IntSet skip;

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
            int x0 = ix0.get(0);
            int y0 = iy0.get(0);
            float ox = this.shiftX;
            float oy = this.shiftY;
            float ov = this.oversample;
            float asc = this.ascent;
            return new GlyphInfo() {
                @Override
                public float getAdvance() {
                    return advance;
                }

                @Override
                public BakedGlyph bake(Function<SheetGlyphInfo, BakedGlyph> glyphBaker) {
                    return glyphBaker.apply(new SheetGlyphInfo() {
                        @Override
                        public int getPixelWidth() {
                            return width;
                        }

                        @Override
                        public int getPixelHeight() {
                            return height;
                        }

                        @Override
                        public float getOversample() {
                            return ov;
                        }

                        @Override
                        public float getBearingX() {
                            return (float) x0 / ov + ox / ov;
                        }

                        @Override
                        public float getBearingY() {
                            return asc + (float) y0 / ov + oy / ov;
                        }

                        @Override
                        public void upload(int xOffset, int yOffset) {
                            NativeImage img = new NativeImage(NativeImage.Format.LUMINANCE, width, height, false);
                            img.copyFromFont(fontInfo, glyphIndex, width, height, scale, scale, ox, oy, 0, 0);
                            img.upload(0, xOffset, yOffset, 0, 0, width, height, false, true);
                        }

                        @Override
                        public boolean isColored() {
                            return false;
                        }
                    });
                }
            };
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
