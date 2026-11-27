package net.chiretallyn.jing_zero.ui.video;

/**
 * Authoritative Palette for JingZero UI Screens (Video &amp; Audio Settings, Splash).
 * <p>
 * Strictly limited to the 31 user-specified Acacia Wood Bark &amp; Dark Diamond Blue colors:
 * <ul>
 *   <li><b>Acacia Wood Bark (Akasya Ağacı Kabuğu):</b> 9 tones ({@code #484336} .. {@code #8D8477})</li>
 *   <li><b>Dark Diamond Blue (Koyu Elmas Mavisi):</b> 22 tones ({@code #00000F} .. {@code #17458F})</li>
 * </ul>
 * Zero Netherite tones.
 */
public final class JZVideoPalette {

    private JZVideoPalette() {}

    // =========================================================================
    // AUTHORITATIVE SPECIFICATION PALETTE (EXACT 31 USER RGB / HEX CODES)
    // =========================================================================

    // Dark Diamond Blue Group (22 Colors)
    public static final int PALETTE_00000F = 0xFF00000F; // 0, 0, 15
    public static final int PALETTE_000020 = 0xFF000020; // 0, 0, 32
    public static final int PALETTE_000722 = 0xFF000722; // 0, 7, 34
    public static final int PALETTE_00002A = 0xFF00002A; // 0, 0, 42
    public static final int PALETTE_00082E = 0xFF00082E; // 0, 8, 46
    public static final int PALETTE_000B2D = 0xFF000B2D; // 0, 11, 45
    public static final int PALETTE_000936 = 0xFF000936; // 0, 9, 54
    public static final int PALETTE_000E3C = 0xFF000E3C; // 0, 14, 60
    public static final int PALETTE_000B45 = 0xFF000B45; // 0, 11, 69
    public static final int PALETTE_001D45 = 0xFF001D45; // 0, 29, 69
    public static final int PALETTE_001352 = 0xFF001352; // 0, 19, 82
    public static final int PALETTE_071953 = 0xFF071953; // 7, 25, 83
    public static final int PALETTE_000F5C = 0xFF000F5C; // 0, 15, 92
    public static final int PALETTE_00214A = 0xFF00214A; // 0, 33, 74
    public static final int PALETTE_002258 = 0xFF002258; // 0, 34, 88
    public static final int PALETTE_00285F = 0xFF00285F; // 0, 40, 95
    public static final int PALETTE_003464 = 0xFF003464; // 0, 52, 100
    public static final int PALETTE_133A72 = 0xFF133A72; // 19, 58, 114
    public static final int PALETTE_00337C = 0xFF00337C; // 0, 51, 124
    public static final int PALETTE_003D7C = 0xFF003D7C; // 0, 61, 124
    public static final int PALETTE_003D7D = 0xFF003D7D; // 0, 61, 125
    public static final int PALETTE_17458F = 0xFF17458F; // 23, 69, 143

    // Acacia Wood Bark Group (9 Colors)
    public static final int PALETTE_484336 = 0xFF484336; // 72, 67, 54
    public static final int PALETTE_504B40 = 0xFF504B40; // 80, 75, 64
    public static final int PALETTE_524C40 = 0xFF524C40; // 82, 76, 64
    public static final int PALETTE_585349 = 0xFF585349; // 88, 83, 73
    public static final int PALETTE_655D53 = 0xFF655D53; // 101, 93, 83
    public static final int PALETTE_696259 = 0xFF696259; // 105, 98, 89
    public static final int PALETTE_7A7164 = 0xFF7A7164; // 122, 113, 100
    public static final int PALETTE_7B7368 = 0xFF7B7368; // 123, 115, 104
    public static final int PALETTE_8D8477 = 0xFF8D8477; // 141, 132, 119

    public static final int[] AUTHORITATIVE_PALETTE = {
        PALETTE_00000F, PALETTE_000020, PALETTE_000722, PALETTE_484336, PALETTE_524C40,
        PALETTE_655D53, PALETTE_7A7164, PALETTE_00002A, PALETTE_000E3C, PALETTE_001352,
        PALETTE_00214A, PALETTE_071953, PALETTE_00285F, PALETTE_00337C, PALETTE_003D7C,
        PALETTE_17458F, PALETTE_504B40, PALETTE_585349, PALETTE_696259, PALETTE_7B7368,
        PALETTE_8D8477, PALETTE_00082E, PALETTE_000B2D, PALETTE_000936, PALETTE_000B45,
        PALETTE_001D45, PALETTE_000F5C, PALETTE_002258, PALETTE_003464, PALETTE_003D7D,
            PALETTE_133A72
    };

    // =========================================================================
    // UI GRADIENT MAPPING: ACACIA WOOD BARK (MAPPED STRICTLY TO 9 BARK TONES)
    // =========================================================================
    public static final int BARK_900 = PALETTE_484336;
    public static final int BARK_850 = PALETTE_484336;
    public static final int BARK_800 = PALETTE_504B40;
    public static final int BARK_750 = PALETTE_504B40;
    public static final int BARK_700 = PALETTE_524C40;
    public static final int BARK_650 = PALETTE_524C40;
    public static final int BARK_600 = PALETTE_585349;
    public static final int BARK_550 = PALETTE_585349;
    public static final int BARK_500 = PALETTE_655D53;
    public static final int BARK_450 = PALETTE_655D53;
    public static final int BARK_400 = PALETTE_696259;
    public static final int BARK_350 = PALETTE_696259;
    public static final int BARK_300 = PALETTE_7A7164;
    public static final int BARK_250 = PALETTE_7A7164;
    public static final int BARK_200 = PALETTE_7B7368;
    public static final int BARK_150 = PALETTE_7B7368;
    public static final int BARK_100 = PALETTE_8D8477;
    public static final int BARK_50  = PALETTE_8D8477;
    public static final int BARK_25  = PALETTE_8D8477;

    // =========================================================================
    // UI GRADIENT MAPPING: DARK DIAMOND BLUE (MAPPED STRICTLY TO 22 BLUE TONES)
    // =========================================================================
    public static final int BLUE_950 = PALETTE_00000F;
    public static final int BLUE_900 = PALETTE_000020;
    public static final int BLUE_850 = PALETTE_000722;
    public static final int BLUE_825 = PALETTE_00002A;
    public static final int BLUE_800 = PALETTE_00082E;
    public static final int BLUE_775 = PALETTE_000B2D;
    public static final int BLUE_750 = PALETTE_000936;
    public static final int BLUE_725 = PALETTE_000E3C;
    public static final int BLUE_700 = PALETTE_000B45;
    public static final int BLUE_675 = PALETTE_001D45;
    public static final int BLUE_650 = PALETTE_001352;
    public static final int BLUE_625 = PALETTE_071953;
    public static final int BLUE_600 = PALETTE_000F5C;
    public static final int BLUE_550 = PALETTE_00214A;
    public static final int BLUE_525 = PALETTE_002258;
    public static final int BLUE_500 = PALETTE_00285F;
    public static final int BLUE_450 = PALETTE_003464;
    public static final int BLUE_400 = PALETTE_133A72;
    public static final int BLUE_350 = PALETTE_00337C;
    public static final int BLUE_300 = PALETTE_00337C;
    public static final int BLUE_250 = PALETTE_003D7C;
    public static final int BLUE_200 = PALETTE_003D7D;
    public static final int BLUE_150 = PALETTE_003D7D;
    public static final int BLUE_100 = PALETTE_17458F;

    public static int withAlpha(int argb, int alpha) {
        return (alpha << 24) | (argb & 0x00FFFFFF);
    }
}
