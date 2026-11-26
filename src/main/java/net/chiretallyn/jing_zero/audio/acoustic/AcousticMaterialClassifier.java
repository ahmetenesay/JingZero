package net.chiretallyn.jing_zero.audio.acoustic;

import net.minecraft.core.BlockPos;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;

import java.util.IdentityHashMap;
import java.util.Locale;

/**
 * Classifies Minecraft blocks directly from their built-in {@link SoundType} and {@link FluidState}
 * without any manual per-block overrides.
 * <p>
 * Unknown / modded {@link SoundType} instances automatically resolve by inspecting their
 * {@code stepSound} {@link ResourceLocation} path tokens.
 */
public final class AcousticMaterialClassifier {

    private AcousticMaterialClassifier() {
    }

    public static AcousticCategory classifyFluid(FluidState fluid) {
        if (fluid == null || fluid.isEmpty()) {
            return AcousticCategory.AIR;
        }
        if (fluid.is(FluidTags.WATER)) {
            return AcousticCategory.LIQUID_WATER;
        }
        if (fluid.is(FluidTags.LAVA)) {
            return AcousticCategory.LIQUID_LAVA;
        }
        return AcousticCategory.LIQUID_WATER;
    }

    public static AcousticCategory classify(BlockGetter level, BlockPos pos, BlockState state) {
        if (state == null || state.isAir()) {
            return AcousticCategory.AIR;
        }
        FluidState fluid = state.getFluidState();
        if (!fluid.isEmpty() && state.getCollisionShape(level, pos).isEmpty()) {
            return classifyFluid(fluid);
        }
        SoundType st = (level instanceof net.minecraft.world.level.LevelReader lr && pos != null)
                ? state.getSoundType(lr, pos, null)
                : state.getSoundType();
        return classifySoundType(st);
    }

    public static AcousticCategory classifySoundType(SoundType st) {
        if (st == null || st == SoundType.EMPTY) {
            return AcousticCategory.AIR;
        }
        AcousticCategory exact = SoundTypeLookup.MAP.get(st);
        if (exact != null) {
            return exact;
        }
        if (st.getStepSound() != null && st.getStepSound().getLocation() != null) {
            return classifyBySoundKey(st.getStepSound().getLocation().getPath());
        }
        return AcousticCategory.DEFAULT_SOLID;
    }

    /**
     * Token-based material classifier on SoundEvent path strings (works identically for modded blocks
     * and in offline/headless unit tests).
     */
    public static AcousticCategory classifyBySoundKey(String soundPath) {
        if (soundPath == null || soundPath.isBlank()) {
            return AcousticCategory.DEFAULT_SOLID;
        }
        String k = soundPath.toLowerCase(Locale.ROOT);
        if (k.contains("water")) return AcousticCategory.LIQUID_WATER;
        if (k.contains("lava")) return AcousticCategory.LIQUID_LAVA;
        if (k.contains("wool") || k.contains("carpet") || k.contains("cloth")
                || k.contains("snow") || k.contains("moss") || k.contains("sponge")
                || k.contains("slime") || k.contains("honey") || k.contains("candle")) {
            return AcousticCategory.WOOL_SOFT;
        }
        if (k.contains("amethyst") || k.contains("crystal") || k.contains("calcite") || k.contains("quartz")) {
            return AcousticCategory.CRYSTAL;
        }
        if (k.contains("metal") || k.contains("iron") || k.contains("copper")
                || k.contains("anvil") || k.contains("chain") || k.contains("steel")
                || k.contains("netherite") || k.contains("lantern")) {
            return AcousticCategory.METAL;
        }
        if (k.contains("glass") || k.contains("ice") || k.contains("froglight")) {
            return AcousticCategory.GLASS;
        }
        if (k.contains("wood") || k.contains("plank") || k.contains("log")
                || k.contains("bamboo") || k.contains("ladder") || k.contains("scaffold")
                || k.contains("bookshelf") || k.contains("sign")) {
            return AcousticCategory.WOOD;
        }
        if (k.contains("sand") || k.contains("gravel") || k.contains("dirt")
                || k.contains("mud") || k.contains("soul") || k.contains("soil")
                || k.contains("clay")) {
            return AcousticCategory.GROUND_LOOSE;
        }
        if (k.contains("sculk")) {
            return AcousticCategory.SCULK_ORGANIC;
        }
        if (k.contains("grass") || k.contains("leaf") || k.contains("leaves")
                || k.contains("vine") || k.contains("crop") || k.contains("plant")
                || k.contains("azalea") || k.contains("fungus") || k.contains("root")) {
            return AcousticCategory.FOLIAGE_ORGANIC;
        }
        if (k.contains("stone") || k.contains("rock") || k.contains("brick")
                || k.contains("slate") || k.contains("basalt") || k.contains("tuff")
                || k.contains("nether") || k.contains("bone") || k.contains("coral")
                || k.contains("pot") || k.contains("obsidian")) {
            return AcousticCategory.STONE;
        }
        return AcousticCategory.DEFAULT_SOLID;
    }

    /**
     * Lazily populated only when live Minecraft {@link BlockState} classification runs,
     * so headless tests of the ray tracer and key classifier do not trigger full MC bootstrap.
     */
    private static final class SoundTypeLookup {
        static final IdentityHashMap<SoundType, AcousticCategory> MAP = new IdentityHashMap<>(128);

        static {
            MAP.put(SoundType.EMPTY, AcousticCategory.AIR);

            // STONE & MASONRY
            MAP.put(SoundType.STONE, AcousticCategory.STONE);
            MAP.put(SoundType.DEEPSLATE, AcousticCategory.STONE);
            MAP.put(SoundType.DEEPSLATE_BRICKS, AcousticCategory.STONE);
            MAP.put(SoundType.DEEPSLATE_TILES, AcousticCategory.STONE);
            MAP.put(SoundType.POLISHED_DEEPSLATE, AcousticCategory.STONE);
            MAP.put(SoundType.BASALT, AcousticCategory.STONE);
            MAP.put(SoundType.TUFF, AcousticCategory.STONE);
            MAP.put(SoundType.NETHERRACK, AcousticCategory.STONE);
            MAP.put(SoundType.NETHER_BRICKS, AcousticCategory.STONE);
            MAP.put(SoundType.NETHER_ORE, AcousticCategory.STONE);
            MAP.put(SoundType.NETHER_GOLD_ORE, AcousticCategory.STONE);
            MAP.put(SoundType.GILDED_BLACKSTONE, AcousticCategory.STONE);
            MAP.put(SoundType.ANCIENT_DEBRIS, AcousticCategory.STONE);
            MAP.put(SoundType.LODESTONE, AcousticCategory.STONE);
            MAP.put(SoundType.BONE_BLOCK, AcousticCategory.STONE);
            MAP.put(SoundType.CORAL_BLOCK, AcousticCategory.STONE);
            MAP.put(SoundType.DRIPSTONE_BLOCK, AcousticCategory.STONE);
            MAP.put(SoundType.POINTED_DRIPSTONE, AcousticCategory.STONE);
            MAP.put(SoundType.MUD_BRICKS, AcousticCategory.STONE);
            MAP.put(SoundType.PACKED_MUD, AcousticCategory.STONE);
            MAP.put(SoundType.DECORATED_POT, AcousticCategory.STONE);
            MAP.put(SoundType.DECORATED_POT_CRACKED, AcousticCategory.STONE);

            // METAL
            MAP.put(SoundType.METAL, AcousticCategory.METAL);
            MAP.put(SoundType.ANVIL, AcousticCategory.METAL);
            MAP.put(SoundType.COPPER, AcousticCategory.METAL);
            MAP.put(SoundType.NETHERITE_BLOCK, AcousticCategory.METAL);
            MAP.put(SoundType.CHAIN, AcousticCategory.METAL);
            MAP.put(SoundType.LANTERN, AcousticCategory.METAL);

            // CRYSTAL / RESONANT MINERAL
            MAP.put(SoundType.AMETHYST, AcousticCategory.CRYSTAL);
            MAP.put(SoundType.AMETHYST_CLUSTER, AcousticCategory.CRYSTAL);
            MAP.put(SoundType.SMALL_AMETHYST_BUD, AcousticCategory.CRYSTAL);
            MAP.put(SoundType.MEDIUM_AMETHYST_BUD, AcousticCategory.CRYSTAL);
            MAP.put(SoundType.LARGE_AMETHYST_BUD, AcousticCategory.CRYSTAL);
            MAP.put(SoundType.CALCITE, AcousticCategory.CRYSTAL);

            // GLASS
            MAP.put(SoundType.GLASS, AcousticCategory.GLASS);
            MAP.put(SoundType.FROGLIGHT, AcousticCategory.GLASS);

            // WOOD & TIMBER
            MAP.put(SoundType.WOOD, AcousticCategory.WOOD);
            MAP.put(SoundType.CHERRY_WOOD, AcousticCategory.WOOD);
            MAP.put(SoundType.BAMBOO_WOOD, AcousticCategory.WOOD);
            MAP.put(SoundType.NETHER_WOOD, AcousticCategory.WOOD);
            MAP.put(SoundType.LADDER, AcousticCategory.WOOD);
            MAP.put(SoundType.SCAFFOLDING, AcousticCategory.WOOD);
            MAP.put(SoundType.BAMBOO, AcousticCategory.WOOD);
            MAP.put(SoundType.STEM, AcousticCategory.WOOD);
            MAP.put(SoundType.HANGING_SIGN, AcousticCategory.WOOD);
            MAP.put(SoundType.NETHER_WOOD_HANGING_SIGN, AcousticCategory.WOOD);
            MAP.put(SoundType.BAMBOO_WOOD_HANGING_SIGN, AcousticCategory.WOOD);
            MAP.put(SoundType.CHERRY_WOOD_HANGING_SIGN, AcousticCategory.WOOD);
            MAP.put(SoundType.CHISELED_BOOKSHELF, AcousticCategory.WOOD);

            // SOFT / HIGHLY ABSORPTIVE (Wool, Snow, Candle, Sponge-like)
            MAP.put(SoundType.WOOL, AcousticCategory.WOOL_SOFT);
            MAP.put(SoundType.SNOW, AcousticCategory.WOOL_SOFT);
            MAP.put(SoundType.POWDER_SNOW, AcousticCategory.WOOL_SOFT);
            MAP.put(SoundType.MOSS, AcousticCategory.WOOL_SOFT);
            MAP.put(SoundType.MOSS_CARPET, AcousticCategory.WOOL_SOFT);
            MAP.put(SoundType.CANDLE, AcousticCategory.WOOL_SOFT);
            MAP.put(SoundType.SLIME_BLOCK, AcousticCategory.WOOL_SOFT);
            MAP.put(SoundType.HONEY_BLOCK, AcousticCategory.WOOL_SOFT);
            MAP.put(SoundType.SHROOMLIGHT, AcousticCategory.WOOL_SOFT);
            MAP.put(SoundType.WART_BLOCK, AcousticCategory.WOOL_SOFT);

            // LOOSE GROUND (Dirt, Sand, Gravel, Mud, Soul)
            MAP.put(SoundType.GRAVEL, AcousticCategory.GROUND_LOOSE);
            MAP.put(SoundType.SAND, AcousticCategory.GROUND_LOOSE);
            MAP.put(SoundType.SUSPICIOUS_SAND, AcousticCategory.GROUND_LOOSE);
            MAP.put(SoundType.SUSPICIOUS_GRAVEL, AcousticCategory.GROUND_LOOSE);
            MAP.put(SoundType.SOUL_SAND, AcousticCategory.GROUND_LOOSE);
            MAP.put(SoundType.SOUL_SOIL, AcousticCategory.GROUND_LOOSE);
            MAP.put(SoundType.ROOTED_DIRT, AcousticCategory.GROUND_LOOSE);
            MAP.put(SoundType.MUD, AcousticCategory.GROUND_LOOSE);
            MAP.put(SoundType.NYLIUM, AcousticCategory.GROUND_LOOSE);

            // FOLIAGE / ORGANIC VEGETATION
            MAP.put(SoundType.GRASS, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.WET_GRASS, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.LILY_PAD, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.BAMBOO_SAPLING, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.SWEET_BERRY_BUSH, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.CROP, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.HARD_CROP, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.VINE, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.NETHER_WART, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.FUNGUS, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.ROOTS, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.WEEPING_VINES, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.TWISTING_VINES, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.NETHER_SPROUTS, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.CAVE_VINES, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.SPORE_BLOSSOM, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.AZALEA, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.FLOWERING_AZALEA, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.PINK_PETALS, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.BIG_DRIPLEAF, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.SMALL_DRIPLEAF, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.HANGING_ROOTS, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.AZALEA_LEAVES, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.GLOW_LICHEN, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.FROGSPAWN, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.MANGROVE_ROOTS, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.MUDDY_MANGROVE_ROOTS, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.CHERRY_SAPLING, AcousticCategory.FOLIAGE_ORGANIC);
            MAP.put(SoundType.CHERRY_LEAVES, AcousticCategory.FOLIAGE_ORGANIC);

            // SCULK / DAMPENING ORGANIC
            MAP.put(SoundType.SCULK, AcousticCategory.SCULK_ORGANIC);
            MAP.put(SoundType.SCULK_SENSOR, AcousticCategory.SCULK_ORGANIC);
            MAP.put(SoundType.SCULK_CATALYST, AcousticCategory.SCULK_ORGANIC);
            MAP.put(SoundType.SCULK_VEIN, AcousticCategory.SCULK_ORGANIC);
            MAP.put(SoundType.SCULK_SHRIEKER, AcousticCategory.SCULK_ORGANIC);
        }
    }
}
