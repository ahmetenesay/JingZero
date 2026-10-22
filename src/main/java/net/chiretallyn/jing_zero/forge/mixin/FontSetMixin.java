package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.font.GlyphInfo;
import com.mojang.blaze3d.font.SheetGlyphInfo;
import net.chiretallyn.jing_zero.font.FontRouter;
import net.chiretallyn.jing_zero.font.FontSetAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.function.Function;

@Mixin(value = FontSet.class, remap = false)
public abstract class FontSetMixin {

    @Shadow(aliases = {"f_95053_", "missingGlyph"}) private BakedGlyph missingGlyph;
    @Shadow(aliases = {"f_95054_", "whiteGlyph"}) private BakedGlyph whiteGlyph;

    @Inject(method = {"reload", "m_95066_"}, at = @At("RETURN"))
    private void onReload(List<?> providers, CallbackInfo ci) {
        // Guarantee that FontSet's internal missingGlyph field is replaced with our non-rendering glyph.
        this.missingGlyph = FontRouter.EMPTY_BAKED_GLYPH;
    }

    @Inject(method = {"getGlyphInfo", "m_243128_"}, at = @At("HEAD"), cancellable = true)
    private void onGetGlyphInfo(int ch, boolean filterFishyGlyphs, CallbackInfoReturnable<GlyphInfo> cir) {
        if (FontRouter.isIgnorableOrControl(ch)) {
            final float advance = (ch == '\t') ? 16.0f : 0.0f;
            cir.setReturnValue(new GlyphInfo() {
                @Override
                public float getAdvance() {
                    return advance;
                }

                @Override
                public float getAdvance(boolean bold) {
                    return advance;
                }

                @Override
                public BakedGlyph bake(Function<SheetGlyphInfo, BakedGlyph> function) {
                    return FontRouter.EMPTY_BAKED_GLYPH;
                }
            });
        }
    }

    @Inject(method = {"getGlyph", "m_95078_"}, at = @At("RETURN"), cancellable = true)
    private void onGetGlyph(int ch, CallbackInfoReturnable<BakedGlyph> cir) {
        BakedGlyph bg = cir.getReturnValue();
        if (bg == null || bg == this.missingGlyph || bg == FontRouter.EMPTY_BAKED_GLYPH) {
            if (FontRouter.isIgnorableOrControl(ch)) {
                cir.setReturnValue(FontRouter.EMPTY_BAKED_GLYPH);
                return;
            }

            // Cross-FontSet Fallback resolution:
            // 1. Check DEFAULT_FONT (minecraft:default) which includes all resourcepack icon providers (e.g. Icons v.1.13.4).
            // 2. Check JING_MENU (League Spartan).
            if (!FontRouter.isResolvingFallback()) {
                try {
                    FontRouter.setResolvingFallback(true);
                    Minecraft mc = Minecraft.getInstance();
                    if (mc != null && mc.font != null) {
                        FontSetAccessor accessor = (FontSetAccessor) mc.font;

                        // Check DEFAULT_FONT first for custom resource pack icons
                        FontSet defaultSet = accessor.jz$getFontSet(FontRouter.DEFAULT_FONT);
                        if (defaultSet != null && defaultSet != (Object) this) {
                            BakedGlyph fallback = defaultSet.getGlyph(ch);
                            if (fallback != null && fallback != this.missingGlyph && fallback != FontRouter.EMPTY_BAKED_GLYPH) {
                                cir.setReturnValue(fallback);
                                return;
                            }
                        }

                        // Check JZ_MAIN for comprehensive Latin/Turkish/symbols/emojis/runes
                        FontSet mainSet = accessor.jz$getFontSet(FontRouter.JZ_MAIN);
                        if (mainSet != null && mainSet != (Object) this && mainSet != defaultSet) {
                            BakedGlyph fallback = mainSet.getGlyph(ch);
                            if (fallback != null && fallback != this.missingGlyph && fallback != FontRouter.EMPTY_BAKED_GLYPH) {
                                cir.setReturnValue(fallback);
                                return;
                            }
                        }
                    }
                } catch (Throwable ignored) {
                } finally {
                    FontRouter.setResolvingFallback(false);
                }
            }

            // Absolute guarantee of ZERO TOFUS:
            // Under no circumstances allow the missingGlyph tofu box to display.
            cir.setReturnValue(FontRouter.EMPTY_BAKED_GLYPH);
        }
    }

    @Inject(method = {"computeBakedGlyph", "m_232564_"}, at = @At("RETURN"), cancellable = true)
    private void onComputeBakedGlyph(int ch, CallbackInfoReturnable<BakedGlyph> cir) {
        if (cir.getReturnValue() == this.missingGlyph || cir.getReturnValue() == null) {
            cir.setReturnValue(FontRouter.EMPTY_BAKED_GLYPH);
        }
    }
}