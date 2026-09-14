package net.chiretallyn.jing_zero.font;

import net.minecraft.client.gui.font.FontSet;
import net.minecraft.resources.ResourceLocation;

public interface FontSetAccessor {
    FontSet jz$getFontSet(ResourceLocation id);
}