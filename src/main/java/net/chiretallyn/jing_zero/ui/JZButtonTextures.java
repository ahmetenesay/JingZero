package net.chiretallyn.jing_zero.ui;

import net.minecraft.resources.ResourceLocation;

/**
 * Selects the optimal beveled stone button texture among the 6 aspect-ratio-matched PNG assets
 * for any button width/height with smooth code-driven rescaling.
 */
public final class JZButtonTextures {

    public static final ResourceLocation STONE_1X1 = new ResourceLocation("jing_zero", "textures/button/stone_button_1x1.png");
    public static final ResourceLocation STONE_5X4 = new ResourceLocation("jing_zero", "textures/button/stone_button_5x4.png");
    public static final ResourceLocation STONE_3X2 = new ResourceLocation("jing_zero", "textures/button/stone_button_3x2.png");
    public static final ResourceLocation STONE_16X9 = new ResourceLocation("jing_zero", "textures/button/stone_button_16x9.png");
    public static final ResourceLocation STONE_21X9 = new ResourceLocation("jing_zero", "textures/button/stone_button_21x9.png");
    public static final ResourceLocation STONE_8X1 = new ResourceLocation("jing_zero", "textures/button/stone_button_8x1.png");

    public static final ResourceLocation ACACIA_DIAMOND = new ResourceLocation("jing_zero", "textures/button/acacia_diamond_button.png");
    public static final ResourceLocation SPRUCE_COPPER = new ResourceLocation("jing_zero", "textures/button/spruce_copper_button.png");

    private static final float[] ASPECTS = {
            1.000f,  // 1024x1024
            1.251f,  // 1120x895
            1.500f,  // 1248x832
            1.778f,  // 1344x756
            2.333f,  // 1493x640
            8.000f   // 2816x352
    };

    private static final ResourceLocation[] TEXTURES = {
            STONE_1X1,
            STONE_5X4,
            STONE_3X2,
            STONE_16X9,
            STONE_21X9,
            STONE_8X1
    };

    private JZButtonTextures() {
    }

    /**
     * Picks the closest aspect-ratio-matched stone button texture using symmetric log-ratio distance.
     */
    public static ResourceLocation selectForDimensions(float width, float height) {
        if (width <= 0.0f || height <= 0.0f) {
            return STONE_8X1;
        }
        return selectForAspect(width / height);
    }

    public static ResourceLocation selectForAspect(float aspectRatio) {
        float clamped = Math.max(0.25f, Math.min(32.0f, aspectRatio));
        double logTarget = Math.log(clamped);
        int bestIdx = 0;
        double bestDist = Double.MAX_VALUE;
        for (int i = 0; i < ASPECTS.length; i++) {
            double dist = Math.abs(logTarget - Math.log(ASPECTS[i]));
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i;
            }
        }
        return TEXTURES[bestIdx];
    }
}
