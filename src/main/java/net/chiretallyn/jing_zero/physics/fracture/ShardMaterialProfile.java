package net.chiretallyn.jing_zero.physics.fracture;

import net.chiretallyn.bepu.physics.constraints.SpringSettings;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.GlassBlock;
import net.minecraft.world.level.block.IceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.StainedGlassBlock;
import net.minecraft.world.level.block.StainedGlassPaneBlock;
import net.minecraft.world.level.block.state.BlockState;

/**
 * <h1>ShardMaterialProfile</h1>
 * Physical material classification mapping Minecraft {@link BlockState}s to real-world BEPUphysics v2
 * density, Coulomb friction, contact spring damping, shard morphology distribution, volumetric dust hue,
 * optical translucency/emission flags, and secondary momentum-break thresholds.
 */
public final class ShardMaterialProfile {

    public static final ShardMaterialProfile DEFAULT_STONE = new ShardMaterialProfile(
            Category.STONE_ORE_BRICK,
            2650.0f, 0.88f, 26.0f, 1.25f, 0.14f, 0.35f, 0.18f,
            1.15f, false, false,
            0.58f, 0.57f, 0.55f, 0.85f, 34.0f,
            ShardMorphology.BLOCK_CHUNK, ShardMorphology.JAGGED_ROCK, ShardMorphology.FLAT_SLAB
    );
    public final Category category;
    public final float densityKgPerM3;
    public final float friction;
    public final float contactSpringFreq;
    public final float contactDampingRatio;
    public final float linearDamping;
    public final float angularDamping;
    public final float linDampFixed60;
    public final float angDampFixed60;
    public final SpringSettings cachedSpringSettings;
    public final float windDragGain;
    public final float countMultiplier;
    public final boolean translucent;
    public final boolean emissive;
    public final float dustR, dustG, dustB;
    public final float dustOpacity;
    public final float secondaryBreakMomentumThreshold;
    public final ShardMorphology[] preferredMorphologies;
    private ShardMaterialProfile(
            Category category,
            float densityKgPerM3,
            float friction,
            float contactSpringFreq,
            float contactDampingRatio,
            float linearDamping,
            float angularDamping,
            float windDragGain,
            float countMultiplier,
            boolean translucent,
            boolean emissive,
            float dustR, float dustG, float dustB,
            float dustOpacity,
            float secondaryBreakMomentumThreshold,
            ShardMorphology... preferredMorphologies) {
        this.category = category;
        this.densityKgPerM3 = densityKgPerM3;
        this.friction = friction;
        this.contactSpringFreq = contactSpringFreq;
        this.contactDampingRatio = contactDampingRatio;
        this.linearDamping = linearDamping;
        this.angularDamping = angularDamping;
        this.linDampFixed60 = (float) Math.pow(Math.max(0.05, 1.0 - linearDamping), 1.0 / 60.0);
        this.angDampFixed60 = (float) Math.pow(Math.max(0.05, 1.0 - angularDamping), 1.0 / 60.0);
        this.cachedSpringSettings = new SpringSettings(contactSpringFreq, contactDampingRatio);
        this.windDragGain = windDragGain;
        this.countMultiplier = countMultiplier;
        this.translucent = translucent;
        this.emissive = emissive;
        this.dustR = dustR;
        this.dustG = dustG;
        this.dustB = dustB;
        this.dustOpacity = dustOpacity;
        this.secondaryBreakMomentumThreshold = secondaryBreakMomentumThreshold;
        this.preferredMorphologies = preferredMorphologies;
    }

    public static ShardMaterialProfile classify(Level level, BlockPos pos, BlockState state) {
        if (state == null || state.isAir()) {
            return DEFAULT_STONE;
        }
        Block block = state.getBlock();
        boolean emissive = state.getLightEmission() > 0
                || state.is(Blocks.GLOWSTONE)
                || state.is(Blocks.SEA_LANTERN)
                || state.is(Blocks.SHROOMLIGHT)
                || state.is(Blocks.MAGMA_BLOCK)
                || state.is(Blocks.CRYING_OBSIDIAN);

        // Extract base map color for realistic block-matched volumetric mineral dust!
        float dr = 0.58f, dg = 0.56f, db = 0.54f;
        try {
            int col = state.getMapColor(level, pos).col;
            if (col != 0) {
                dr = Math.max(0.12f, ((col >> 16) & 0xFF) / 255.0f);
                dg = Math.max(0.12f, ((col >> 8) & 0xFF) / 255.0f);
                db = Math.max(0.12f, (col & 0xFF) / 255.0f);
            }
        } catch (Throwable ignored) {
        }

        // 1. Glass, Stained Glass, Panes, Ice, Crystals (translucent razor shards + fragile secondary shatter)
        if (block instanceof GlassBlock
                || block instanceof StainedGlassBlock
                || block instanceof StainedGlassPaneBlock
                || block instanceof IceBlock
                || state.is(BlockTags.ICE)
                || state.is(Blocks.GLASS)
                || state.is(Blocks.TINTED_GLASS)
                || state.is(Blocks.GLASS_PANE)
                || state.is(Blocks.AMETHYST_BLOCK)
                || state.is(Blocks.BUDDING_AMETHYST)
                || state.is(Blocks.SLIME_BLOCK)
                || state.is(Blocks.HONEY_BLOCK)) {
            boolean isIce = block instanceof IceBlock || state.is(BlockTags.ICE);
            return new ShardMaterialProfile(
                    Category.GLASS_ICE,
                    isIce ? 920.0f : 2400.0f,
                    isIce ? 0.12f : 0.45f,
                    34.0f,
                    0.82f,
                    0.08f,
                    0.18f,
                    0.22f,
                    1.45f,
                    true,
                    emissive,
                    isIce ? 0.78f : dr, isIce ? 0.90f : dg, isIce ? 1.0f : db,
                    isIce ? 0.65f : 0.35f,
                    2.6f,
                    ShardMorphology.SHARP_GLASS_SHARD, ShardMorphology.FLAT_SLAB, ShardMorphology.JAGGED_ROCK
            );
        }

        // 2. Foliage, Leaves, Grass, Flowers, Vines (lightweight fluttering leaf chips + low mass)
        if (block instanceof LeavesBlock
                || state.is(BlockTags.LEAVES)
                || state.is(BlockTags.FLOWERS)
                || state.is(BlockTags.SAPLINGS)
                || state.is(BlockTags.CROPS)
                || state.is(Blocks.GRASS)
                || state.is(Blocks.TALL_GRASS)
                || state.is(Blocks.FERN)
                || state.is(Blocks.LARGE_FERN)
                || state.is(Blocks.VINE)
                || state.is(Blocks.MOSS_BLOCK)
                || state.is(Blocks.MOSS_CARPET)) {
            return new ShardMaterialProfile(
                    Category.FOLIAGE_LIGHT,
                    140.0f,
                    0.82f,
                    14.0f,
                    1.45f,
                    0.95f,
                    0.90f,
                    3.80f,
                    1.05f,
                    false,
                    emissive,
                    dr, dg, db,
                    0.45f,
                    1.1f,
                    ShardMorphology.LEAF_CHIP
            );
        }

        // 3. Sand, Gravel, Dirt, Mud, Snow, Clay (granular clumps, heavy dust, zero bounce)
        if (state.is(BlockTags.SAND)
                || state.is(BlockTags.DIRT)
                || state.is(BlockTags.SNOW)
                || state.is(Blocks.GRAVEL)
                || state.is(Blocks.CLAY)
                || state.is(Blocks.SOUL_SAND)
                || state.is(Blocks.SOUL_SOIL)
                || state.is(Blocks.MUD)
                || state.is(Blocks.FARMLAND)
                || state.is(Blocks.MYCELIUM)
                || state.is(Blocks.PODZOL)) {
            return new ShardMaterialProfile(
                    Category.GRANULAR_SOIL,
                    1550.0f,
                    0.95f,
                    18.0f,
                    1.45f,
                    0.24f,
                    0.55f,
                    0.35f,
                    1.50f,
                    false,
                    emissive,
                    dr, dg, db,
                    1.35f,
                    11.0f,
                    ShardMorphology.GRANULAR_CLUMP, ShardMorphology.BLOCK_CHUNK
            );
        }

        // 4. Wood, Logs, Planks, Bamboo, Wooden Structures (elongated fibrous splinters & wedges)
        if (state.is(BlockTags.LOGS)
                || state.is(BlockTags.PLANKS)
                || state.is(BlockTags.WOODEN_FENCES)
                || state.is(BlockTags.WOODEN_DOORS)
                || state.is(BlockTags.WOODEN_SLABS)
                || state.is(BlockTags.WOODEN_STAIRS)
                || state.is(BlockTags.WOODEN_TRAPDOORS)
                || state.is(BlockTags.BAMBOO_BLOCKS)
                || state.is(Blocks.BOOKSHELF)
                || state.is(Blocks.CRAFTING_TABLE)
                || state.is(Blocks.BARREL)
                || state.is(Blocks.CHEST)) {
            return new ShardMaterialProfile(
                    Category.WOOD_FIBER,
                    760.0f,
                    0.78f,
                    24.0f,
                    1.12f,
                    0.18f,
                    0.34f,
                    0.42f,
                    1.20f,
                    false,
                    emissive,
                    dr, dg, db,
                    0.65f,
                    18.0f,
                    ShardMorphology.LONG_SPLINTER, ShardMorphology.FLAT_SLAB, ShardMorphology.BLOCK_CHUNK
            );
        }

        // 5. Dense Metals, Ores, Obsidian, Anvil (ultra-heavy angular chunks)
        if (state.is(BlockTags.BEACON_BASE_BLOCKS)
                || state.is(BlockTags.ANVIL)
                || state.is(Blocks.OBSIDIAN)
                || state.is(Blocks.CRYING_OBSIDIAN)
                || state.is(Blocks.ANCIENT_DEBRIS)
                || state.is(Blocks.IRON_BLOCK)
                || state.is(Blocks.GOLD_BLOCK)
                || state.is(Blocks.COPPER_BLOCK)
                || state.is(Blocks.NETHERITE_BLOCK)
                || block instanceof IronBarsBlock) {
            return new ShardMaterialProfile(
                    Category.METAL_HARD,
                    5400.0f,
                    0.76f,
                    32.0f,
                    1.05f,
                    0.08f,
                    0.24f,
                    0.06f,
                    0.95f,
                    false,
                    emissive,
                    dr, dg, db,
                    0.55f,
                    9999.0f,
                    ShardMorphology.BLOCK_CHUNK, ShardMorphology.JAGGED_ROCK
            );
        }

        // 6. Default: Stone, Deepslate, Cobble, Brick, Terracotta, Sandstone, Glowstone, Concrete
        return new ShardMaterialProfile(
                Category.STONE_ORE_BRICK,
                2650.0f,
                0.88f,
                26.0f,
                1.25f,
                0.14f,
                0.35f,
                0.18f,
                1.15f,
                false,
                emissive,
                dr, dg, db,
                0.90f,
                34.0f,
                ShardMorphology.BLOCK_CHUNK, ShardMorphology.JAGGED_ROCK, ShardMorphology.FLAT_SLAB
        );
    }

    /**
     * Returns whether a block is structurally fragile enough to be shattered by high-momentum flying debris.
     */
    public static boolean isFragileToMomentumImpact(BlockState state) {
        if (state == null || state.isAir()) return false;
        Block b = state.getBlock();
        return b instanceof GlassBlock
                || b instanceof StainedGlassBlock
                || b instanceof StainedGlassPaneBlock
                || b instanceof IceBlock
                || b instanceof LeavesBlock
                || state.is(BlockTags.ICE)
                || state.is(BlockTags.LEAVES)
                || state.is(BlockTags.FLOWERS)
                || state.is(Blocks.GLASS)
                || state.is(Blocks.GLASS_PANE)
                || state.is(Blocks.TINTED_GLASS)
                || state.is(Blocks.LANTERN)
                || state.is(Blocks.SOUL_LANTERN)
                || state.is(Blocks.TORCH)
                || state.is(Blocks.WALL_TORCH)
                || state.is(Blocks.FLOWER_POT)
                || state.is(Blocks.GLOWSTONE);
    }

    public enum Category {
        STONE_ORE_BRICK,
        METAL_HARD,
        WOOD_FIBER,
        GRANULAR_SOIL,
        GLASS_ICE,
        FOLIAGE_LIGHT
    }

    public enum ShardMorphology {
        BLOCK_CHUNK,
        LONG_SPLINTER,
        SHARP_GLASS_SHARD,
        FLAT_SLAB,
        GRANULAR_CLUMP,
        JAGGED_ROCK,
        LEAF_CHIP
    }
}
