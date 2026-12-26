package net.chiretallyn.jing_zero.compat.jei;

import net.chiretallyn.jing_zero.ui.video.JZVideoPalette;

/**
 * JEI Skia theme color tokens mapped strictly to JingZero's authoritative 31-color
 * Acacia Wood Bark &amp; Dark Diamond Blue {@link JZVideoPalette}.
 */
public final class JeiSkiaThemePalette {

    private JeiSkiaThemePalette() {
    }

    // Panel & drawer surfaces (Dark Diamond Blue)
    public static final int PANEL_BG = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_950, 0xD8);
    public static final int PANEL_BG_GRADIENT_BOTTOM = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_900, 0xE6);
    public static final int PANEL_BORDER = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_350, 0xCC);
    public static final int PANEL_HEADER_BG = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_800, 0xE0);

    // Search bar
    public static final int SEARCH_BG = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_950, 0xEC);
    public static final int SEARCH_BORDER_IDLE = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_450, 0xB8);
    public static final int SEARCH_BORDER_FOCUSED = JZVideoPalette.BLUE_100;

    // Ingredient slots
    public static final int SLOT_BG = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_850, 0xA8);
    public static final int SLOT_BORDER = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_550, 0x80);
    public static final int SLOT_HOVER_FILL = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_200, 0x55);
    public static final int SLOT_HOVER_BORDER = JZVideoPalette.BLUE_100;

    // Category tabs & buttons (Acacia Bark accents)
    public static final int TAB_IDLE_BG = JZVideoPalette.withAlpha(JZVideoPalette.BARK_800, 0xCC);
    public static final int TAB_ACTIVE_BG = JZVideoPalette.withAlpha(JZVideoPalette.BARK_500, 0xE8);
    public static final int TAB_BORDER = JZVideoPalette.withAlpha(JZVideoPalette.BARK_200, 0xC0);

    // Divider & scrollbar
    public static final int DIVIDER = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_400, 0x99);
    public static final int SCROLL_TRACK = JZVideoPalette.withAlpha(JZVideoPalette.BLUE_900, 0xA0);
    public static final int SCROLL_THUMB = JZVideoPalette.withAlpha(JZVideoPalette.BARK_300, 0xD8);
}
